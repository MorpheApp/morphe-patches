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
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.MessageLite;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.Menu.MenuIcon;
import app.morphe.extension.shared.innertube.Menu.MenuItem;
import app.morphe.extension.shared.innertube.Menu.MenuNavigationItemRenderer;
import app.morphe.extension.shared.innertube.Menu.MenuText;
import app.morphe.extension.shared.innertube.Menu.MenuTextRun;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * Adds Smart loudness control to the player menu.
 */
@SuppressWarnings({"unused", "deprecation"})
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

    private SmartLoudnessMenuPatch() {
    }

    private static boolean isSmartLoudnessItem(@Nullable Object item) throws InvalidProtocolBufferException {
        return item instanceof MessageLite message
                && MenuItem.parseFrom(message.toByteArray()).getMenuNavigationItemRenderer().getMorpheSmartLoudness();
    }

    /**
     * Injection point.
     *
     * @param items The items that the app adds to the end of the player menu.
     * @return The menu item renderer of the Smart loudness item, or null if the menu gets none.
     */
    @Nullable
    public static byte[] getSmartLoudnessMenuItem(List<?> items) {
        try {
            if (!Settings.SMART_LOUDNESS.get()) return null;
            for (Object item : items) {
                if (isSmartLoudnessItem(item)) return null;
            }

            // No command, so the app only closes the menu when the item is clicked.
            return MenuItem.newBuilder()
                    .setMenuNavigationItemRenderer(MenuNavigationItemRenderer.newBuilder()
                            .setText(MenuText.newBuilder()
                                    .addRuns(MenuTextRun.newBuilder().setText(str("morphe_music_smart_loudness_title"))))
                            .setIcon(MenuIcon.newBuilder().setIconType(ICON_TYPE_SETTINGS_MATERIAL))
                            .setMorpheSmartLoudness(true))
                    .build()
                    .toByteArray();
        } catch (Exception ex) {
            Logger.printException(() -> "getSmartLoudnessMenuItem failure", ex);
            return null;
        }
    }

    /**
     * Injection point.
     *
     * @param item The item of {@link #getSmartLoudnessMenuItem(List)}.
     * @return The items with the Smart loudness item at the end.
     */
    public static List<?> addSmartLoudnessMenuItem(List<?> items, Object item) {
        List<Object> newItems = new ArrayList<>(items);
        newItems.add(item);
        return newItems;
    }

    /**
     * Injection point.
     * Called on the main thread when an item of a menu is clicked, before the app closes the menu.
     */
    public static void onMenuItemClick(@Nullable Object item) {
        try {
            if (Settings.SMART_LOUDNESS.get() && isSmartLoudnessItem(item)) {
                // After the menu is closed.
                Utils.runOnMainThread(SmartLoudnessMenuPatch::showDialog);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onMenuItemClick failure", ex);
        }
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

            ScrollView scroll = new ScrollView(activity);
            scroll.addView(content);
            LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.0f);

            new CustomDialog.Builder(activity)
                    .setTitle(str("morphe_music_smart_loudness_title"))
                    .addContent(scroll, scrollParams)
                    .setOkButton(str("morphe_settings_close"))
                    .show();
        } catch (Exception ex) {
            Logger.printException(() -> "showDialog failure", ex);
        }
    }

    private static void addTargetViews(Context context, LinearLayout content) {
        LinearLayout targetRow = new LinearLayout(context);
        TextView targetLabel = label(context, str("morphe_music_smart_loudness_target_title"), TEXT_SIZE_TITLE);
        targetLabel.setTypeface(Typeface.DEFAULT_BOLD);
        targetRow.addView(targetLabel, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView targetValue = label(context, targetText(SmartLoudnessPatch.target()), TEXT_SIZE_TITLE);
        targetRow.addView(targetValue);
        content.addView(targetRow);

        SeekBar slider = new SeekBar(context);
        slider.setContentDescription(str("morphe_music_smart_loudness_target_title"));
        slider.setMax(SmartLoudnessPatch.MAX_TARGET - SmartLoudnessPatch.MIN_TARGET);
        slider.setProgress(SmartLoudnessPatch.target() - SmartLoudnessPatch.MIN_TARGET);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (!fromUser) return;
                final int target = SmartLoudnessPatch.MIN_TARGET + progress;
                Settings.SMART_LOUDNESS_TARGET.save(target);
                targetValue.setText(targetText(target));
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
            }
        });
        content.addView(slider);

        LinearLayout limits = new LinearLayout(context);
        limits.addView(label(context, targetText(SmartLoudnessPatch.MIN_TARGET), TEXT_SIZE_CAPTION),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView maxLabel = label(context, targetText(SmartLoudnessPatch.MAX_TARGET), TEXT_SIZE_CAPTION);
        maxLabel.setGravity(Gravity.END);
        limits.addView(maxLabel);
        content.addView(limits);
    }

    private static void addGainViews(Activity activity, LinearLayout content) {
        TextView gainLabel = label(activity, str("morphe_music_smart_loudness_max_gain"), TEXT_SIZE_TITLE);
        gainLabel.setTypeface(Typeface.DEFAULT_BOLD);
        gainLabel.setPadding(0, Dim.dp16, 0, 0);
        content.addView(gainLabel);

        TextView warning = label(activity, "", TEXT_SIZE_BODY);
        warning.setPadding(0, 0, 0, Dim.dp8);
        warning.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);

        RadioGroup gains = new RadioGroup(activity);
        gains.setOrientation(activity.getResources().getConfiguration().fontScale >= LARGE_FONT_SCALE
                ? RadioGroup.VERTICAL
                : RadioGroup.HORIZONTAL);
        final int[] buttonIds = new int[SmartLoudnessPatch.MAX_GAIN_OPTIONS_DB.length];
        for (int i = 0; i < buttonIds.length; i++) {
            final int gain = SmartLoudnessPatch.MAX_GAIN_OPTIONS_DB[i];
            RadioButton button = new RadioButton(activity);
            final int buttonId = View.generateViewId();
            buttonIds[i] = buttonId;
            button.setId(buttonId);
            button.setText(str("morphe_music_smart_loudness_gain_value", gain));
            button.setTextColor(ThemeUtils.getDialogTextColor());
            gains.addView(button);
            if (gain == SmartLoudnessPatch.maximumGainDb()) gains.check(buttonId);

            button.setOnClickListener(view -> {
                Runnable apply = () -> {
                    Settings.SMART_LOUDNESS_MAX_GAIN.save(gain);
                    gains.check(buttonId);
                    updateGainWarning(warning);
                };
                if (needsHighGainConfirmation(gain)) {
                    // Keep the saved option checked until the gain is confirmed.
                    gains.check(buttonIds[indexOfGainOption(SmartLoudnessPatch.maximumGainDb())]);
                    confirmHighGain(activity, gain, apply);
                } else {
                    apply.run();
                }
            });
        }
        content.addView(gains);
        content.addView(warning);
        updateGainWarning(warning);

        Switch autoLimit = new Switch(activity);
        autoLimit.setText(str("morphe_music_smart_loudness_auto_limit"));
        autoLimit.setTextColor(ThemeUtils.getDialogTextColor());
        autoLimit.setMinHeight(Dim.dp48);
        autoLimit.setSwitchPadding(Dim.dp8);
        autoLimit.setChecked(Settings.SMART_LOUDNESS_AUTO_LIMIT.get());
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
        content.addView(label(activity, str("morphe_music_smart_loudness_auto_limit_summary"), TEXT_SIZE_BODY));
    }

    private static void addSongBoostViews(Context context, LinearLayout content) {
        LinearLayout boostRow = new LinearLayout(context);
        boostRow.setPadding(0, Dim.dp16, 0, 0);
        TextView boostLabel = label(context, str("morphe_music_smart_loudness_song_boost"), TEXT_SIZE_TITLE);
        boostLabel.setTypeface(Typeface.DEFAULT_BOLD);
        boostRow.addView(boostLabel, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView boostValue = label(context, songBoostText(SmartLoudnessPatch.songBoostPercent()), TEXT_SIZE_TITLE);
        boostRow.addView(boostValue);
        content.addView(boostRow);

        SeekBar slider = new SeekBar(context);
        slider.setContentDescription(str("morphe_music_smart_loudness_song_boost"));
        slider.setMax(SmartLoudnessPatch.MAX_SONG_BOOST_PERCENT);
        slider.setProgress(SmartLoudnessPatch.songBoostPercent());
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
        content.addView(slider);
        content.addView(label(context, str("morphe_music_smart_loudness_song_boost_summary"), TEXT_SIZE_BODY));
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

    private static int indexOfGainOption(int gain) {
        for (int i = 0; i < SmartLoudnessPatch.MAX_GAIN_OPTIONS_DB.length; i++) {
            if (SmartLoudnessPatch.MAX_GAIN_OPTIONS_DB[i] == gain) return i;
        }
        return 0;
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

    private static TextView label(Context context, String text, int textSizeSp) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextSize(textSizeSp);
        view.setTextColor(ThemeUtils.getDialogTextColor());
        return view;
    }

    private static void updateGainWarning(TextView warning) {
        warning.setText(str("morphe_music_smart_loudness_gain_warning", SmartLoudnessPatch.effectiveMaxGainDb()));
        warning.setVisibility(SmartLoudnessPatch.maximumGainDb() > SmartLoudnessPatch.DEFAULT_MAX_GAIN_DB
                ? View.VISIBLE
                : View.GONE);
    }
}
