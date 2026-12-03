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

@SuppressWarnings("unused")
public final class SmartLoudnessMenuPatch {
    private static final int ICON_TYPE_SETTINGS = 189;

    private SmartLoudnessMenuPatch() {
    }

    private static boolean isSmartLoudnessItem(@Nullable Object item) throws InvalidProtocolBufferException {
        return item instanceof MessageLite message
                && MenuItem.parseFrom(message.toByteArray()).getMenuNavigationItemRenderer().getMorpheSmartLoudness();
    }

    @Nullable
    public static byte[] getMenuItem(List<?> items) {
        try {
            if (!Settings.SMART_LOUDNESS.get()) return null;
            for (Object item : items) {
                if (isSmartLoudnessItem(item)) return null;
            }
            return MenuItem.newBuilder()
                    .setMenuNavigationItemRenderer(MenuNavigationItemRenderer.newBuilder()
                            .setText(MenuText.newBuilder().addRuns(MenuTextRun.newBuilder()
                                    .setText(str("morphe_music_smart_loudness_title"))))
                            .setIcon(MenuIcon.newBuilder().setIconType(ICON_TYPE_SETTINGS))
                            .setMorpheSmartLoudness(true))
                    .build().toByteArray();
        } catch (Exception ex) {
            Logger.printException(() -> "getMenuItem failure", ex);
            return null;
        }
    }

    public static List<?> appendMenuItem(List<?> items, Object item) {
        var result = new ArrayList<Object>(items);
        result.add(item);
        return result;
    }

    public static void onMenuItemClick(@Nullable Object item) {
        try {
            if (Settings.SMART_LOUDNESS.get() && isSmartLoudnessItem(item)) {
                Utils.runOnMainThread(SmartLoudnessMenuPatch::showTargetDialog);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onMenuItemClick failure", ex);
        }
    }

    private static void showTargetDialog() {
        Activity activity = Utils.getActivity();
        if (activity == null || activity.isFinishing() || !Settings.SMART_LOUDNESS.get()) return;

        var dialog = CustomDialog.create(activity, str("morphe_music_smart_loudness_title"),
                null, null, str("morphe_settings_close"), () -> {}, null, null, null, false);
        var scroll = new ScrollView(activity);
        var content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, 0, 0, Dim.dp16);
        scroll.addView(content);
        dialog.second.addView(scroll, 1);

        var targetRow = new LinearLayout(activity);
        var targetLabel = label(activity, str("morphe_music_smart_loudness_target_title"), 16);
        targetLabel.setTypeface(Typeface.DEFAULT_BOLD);
        targetRow.addView(targetLabel, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        var targetValue = label(activity, str("morphe_music_smart_loudness_target_value", SmartLoudnessPatch.target()), 16);
        targetRow.addView(targetValue);
        content.addView(targetRow);

        var slider = new SeekBar(activity);
        slider.setContentDescription(str("morphe_music_smart_loudness_target_title"));
        slider.setMax(SmartLoudnessPatch.MAX_TARGET - SmartLoudnessPatch.MIN_TARGET);
        slider.setProgress(SmartLoudnessPatch.target() - SmartLoudnessPatch.MIN_TARGET);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (!fromUser) return;
                int target = SmartLoudnessPatch.MIN_TARGET + progress;
                Settings.SMART_LOUDNESS_TARGET.save(target);
                targetValue.setText(str("morphe_music_smart_loudness_target_value", target));
            }

            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        content.addView(slider);

        var limits = new LinearLayout(activity);
        limits.addView(label(activity, str("morphe_music_smart_loudness_target_value",
                SmartLoudnessPatch.MIN_TARGET), 12), new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        var maxLabel = label(activity, str("morphe_music_smart_loudness_target_value",
                SmartLoudnessPatch.MAX_TARGET), 12);
        maxLabel.setGravity(Gravity.END);
        limits.addView(maxLabel);
        content.addView(limits);

        var gainLabel = label(activity, str("morphe_music_smart_loudness_max_gain"), 16);
        gainLabel.setTypeface(Typeface.DEFAULT_BOLD);
        gainLabel.setPadding(0, Dim.dp16, 0, 0);
        content.addView(gainLabel);

        var gains = new RadioGroup(activity);
        gains.setOrientation(activity.getResources().getConfiguration().fontScale >= 1.5f
                ? RadioGroup.VERTICAL : RadioGroup.HORIZONTAL);
        var warning = label(activity, "", 14);
        warning.setPadding(0, 0, 0, Dim.dp8);
        warning.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        for (int gain : new int[]{SmartLoudnessPatch.DEFAULT_MAX_GAIN_DB, 6, SmartLoudnessPatch.MAX_GAIN_DB}) {
            var button = new RadioButton(activity);
            button.setId(View.generateViewId());
            button.setText(str("morphe_music_smart_loudness_gain_value", gain));
            button.setTextColor(ThemeUtils.getDialogTextColor());
            gains.addView(button);
            if (gain == SmartLoudnessPatch.maximumGainDb()) gains.check(button.getId());
            button.setOnClickListener(view -> {
                Runnable apply = () -> {
                    Settings.SMART_LOUDNESS_MAX_GAIN.save(gain);
                    gains.check(button.getId());
                    updateGainWarning(warning);
                };
                if (needsHighGainConfirmation(gain)) {
                    int saved = SmartLoudnessPatch.maximumGainDb();
                    int index = (saved - SmartLoudnessPatch.DEFAULT_MAX_GAIN_DB) / 3;
                    gains.check(gains.getChildAt(index).getId());
                    confirmHighGain(activity, gain, apply);
                } else {
                    apply.run();
                }
            });
        }
        content.addView(gains);
        content.addView(warning);
        updateGainWarning(warning);

        var limit = new Switch(activity);
        limit.setText(str("morphe_music_smart_loudness_auto_limit"));
        limit.setTextColor(ThemeUtils.getDialogTextColor());
        limit.setMinHeight(Dim.dp48);
        limit.setSwitchPadding(Dim.dp8);
        limit.setChecked(Settings.SMART_LOUDNESS_AUTO_LIMIT.get());
        limit.setOnClickListener(view -> {
            final boolean checked = limit.isChecked();
            Runnable apply = () -> {
                Settings.SMART_LOUDNESS_AUTO_LIMIT.save(checked);
                limit.setChecked(checked);
                updateGainWarning(warning);
            };
            final int gain = SmartLoudnessPatch.maximumGainDb();
            if (!checked && needsHighGainConfirmation(gain)) {
                limit.setChecked(true);
                confirmHighGain(activity, gain, apply);
            } else {
                apply.run();
            }
        });
        content.addView(limit);
        content.addView(label(activity, str("morphe_music_smart_loudness_auto_limit_summary"), 14));
        Utils.showDialog(activity, dialog.first);
    }

    private static boolean needsHighGainConfirmation(int gain) {
        return gain > SmartLoudnessPatch.DEFAULT_MAX_GAIN_DB && gain > Settings.SMART_LOUDNESS_CONFIRMED_GAIN.get();
    }

    private static void confirmHighGain(Activity activity, int gain, Runnable apply) {
        var confirmation = CustomDialog.create(activity, str("morphe_music_smart_loudness_max_gain"),
                str("morphe_music_smart_loudness_confirm_gain", gain), null, null, () -> {
                    Settings.SMART_LOUDNESS_CONFIRMED_GAIN.save(gain);
                    apply.run();
                }, () -> {}, null, null, false);
        Utils.showDialog(activity, confirmation.first);
    }

    private static TextView label(Context context, String text, int size) {
        var view = new TextView(context);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(ThemeUtils.getDialogTextColor());
        return view;
    }

    private static void updateGainWarning(TextView warning) {
        warning.setText(str("morphe_music_smart_loudness_gain_warning", SmartLoudnessPatch.effectiveMaxGainDb()));
        warning.setVisibility(SmartLoudnessPatch.maximumGainDb() > SmartLoudnessPatch.DEFAULT_MAX_GAIN_DB
                ? View.VISIBLE : View.GONE);
    }
}
