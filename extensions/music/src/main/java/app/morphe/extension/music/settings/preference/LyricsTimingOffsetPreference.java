/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7173
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.Nullable;

import app.morphe.extension.music.patches.lyrics.LyricsManager;
import app.morphe.extension.music.patches.lyrics.derive.LyricsOutputDevice;
import app.morphe.extension.music.patches.lyrics.derive.LyricsOutputDeviceMonitor;
import app.morphe.extension.music.patches.lyrics.storage.LyricsDeviceOffsetStore;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.settings.preference.SeekBarPreference.SeekBarConfig;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SliderMoved;
import app.morphe.extension.shared.utils.ActivityUtils;

/** Timing offset of lyrics, miniplayer and MediaSession, plus the active output device. */
@SuppressWarnings({"unused", "deprecation"})
public final class LyricsTimingOffsetPreference extends Preference {

    private static final SeekBarConfig DEVICE_CONFIG =
            new SeekBarConfig(Settings.LYRICS_OFFSET_MS, -5000, 5000, 100, "ms");

    private boolean dialogOpen;

    public LyricsTimingOffsetPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        setTitle(str("morphe_music_lyrics_timing_offset_title"));
        updateSummary();
        setOnPreferenceClickListener(preference -> {
            showDialog(getContext());
            return true;
        });
    }

    private void updateSummary() {
        final LyricsOutputDevice device = LyricsOutputDeviceMonitor.getCurrent();
        final String deviceSummary = device == null || device.key().isEmpty()
                ? str("morphe_music_lyrics_device_offset_none")
                : device.label() + " " + LyricsDeviceOffsetStore.get(device.key()) + "ms";
        setSummary(Settings.LYRICS_OFFSET_MS.get() + "ms · "
                + Settings.LYRICS_MINI_NEXT_OFFSET_MS.get() + "ms · " + deviceSummary);
    }

    @Override
    protected void onBindView(View view) {
        updateSummary();
        super.onBindView(view);
    }

    private void showDialog(Context context) {
        if (dialogOpen || !ActivityUtils.canShowDialog(context)) {
            return;
        }
        SeekBarConfig globalConfig = SeekBarPreference.configFor(Settings.LYRICS_OFFSET_MS);
        SeekBarConfig miniConfig = SeekBarPreference.configFor(Settings.LYRICS_MINI_NEXT_OFFSET_MS);
        if (globalConfig == null || miniConfig == null) {
            return;
        }
        LyricsOutputDeviceMonitor.refreshFromSystem();
        final LyricsOutputDevice device = LyricsOutputDeviceMonitor.getCurrent();
        final boolean hasDevice = device != null && !device.key().isEmpty();
        final int deviceInitial = hasDevice ? LyricsDeviceOffsetStore.get(device.key()) : 0;

        int[] globalOffset = {Settings.LYRICS_OFFSET_MS.get()};
        int[] miniOffset = {Settings.LYRICS_MINI_NEXT_OFFSET_MS.get()};
        int[] deviceOffset = {deviceInitial};

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(0, Dim.dp4, 0, Dim.dp4);

        OffsetRow globalRow = addOffsetSection(context, container,
                str("morphe_music_lyrics_offset_ms_title"),
                str("morphe_music_lyrics_offset_ms_summary"),
                globalConfig, globalOffset[0], value -> globalOffset[0] = value);
        OffsetRow miniRow = addOffsetSection(context, container,
                str("morphe_music_lyrics_mini_next_offset_ms_title"),
                str("morphe_music_lyrics_mini_next_offset_ms_summary"),
                miniConfig, miniOffset[0], value -> miniOffset[0] = value);

        container.addView(CustomDialog.createSectionTitle(context,
                str("morphe_music_lyrics_device_offset_title")));
        String deviceLabel = hasDevice ? device.label() : str("morphe_music_lyrics_device_offset_none");
        TextView deviceSummary = CustomDialog.createSecondaryText(context,
                str("morphe_music_lyrics_device_offset_summary", deviceLabel), 12f);
        deviceSummary.setPadding(Dim.dp2, 0, Dim.dp2, Dim.dp6);
        container.addView(deviceSummary, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        OffsetRow deviceRow = addOffsetSection(context, container,
                deviceLabel, str("morphe_music_lyrics_device_offset_hint"),
                DEVICE_CONFIG, deviceOffset[0], value -> deviceOffset[0] = value);
        deviceRow.label.setEnabled(hasDevice);
        deviceRow.seekBar.setEnabled(hasDevice);

        TextView hint = CustomDialog.createSecondaryText(
                context, str("morphe_music_lyrics_timing_offset_hint"), 12.5f);
        hint.setPadding(Dim.dp2, Dim.dp12, Dim.dp2, Dim.dp4);
        container.addView(hint, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        CustomDialog dialog = new CustomDialog.Builder(context)
                .setTitle(str("morphe_music_lyrics_timing_offset_title"))
                .addScrollableContent(container)
                .setOkButton(str("morphe_settings_save"), () -> {
                    Settings.LYRICS_OFFSET_MS.save(globalOffset[0]);
                    Settings.LYRICS_MINI_NEXT_OFFSET_MS.save(miniOffset[0]);
                    if (hasDevice) {
                        LyricsManager.getInstance().setDeviceOffsetMs(deviceOffset[0]);
                    }
                    updateSummary();
                })
                .setCancelButton()
                .setNeutralButton(str("morphe_settings_reset"), () -> {
                    Settings.LYRICS_OFFSET_MS.resetToDefault();
                    Settings.LYRICS_MINI_NEXT_OFFSET_MS.resetToDefault();
                    globalOffset[0] = Settings.LYRICS_OFFSET_MS.get();
                    miniOffset[0] = Settings.LYRICS_MINI_NEXT_OFFSET_MS.get();
                    deviceOffset[0] = 0;
                    globalRow.sync(globalConfig, globalOffset[0]);
                    miniRow.sync(miniConfig, miniOffset[0]);
                    deviceRow.sync(DEVICE_CONFIG, deviceOffset[0]);
                    if (hasDevice) {
                        LyricsManager.getInstance().setDeviceOffsetMs(0);
                    }
                    updateSummary();
                })
                .build();
        dialog.getDialog().setOnDismissListener(d -> dialogOpen = false);
        dialogOpen = true;
        try {
            dialog.show();
        } catch (WindowManager.BadTokenException ex) {
            dialogOpen = false;
            Logger.printDebug(() -> "Could not show timing offset dialog", ex);
        }
    }

    private static final class OffsetRow {
        final TextView label;
        final SeekBar seekBar;

        OffsetRow(TextView label, SeekBar seekBar) {
            this.label = label;
            this.seekBar = seekBar;
        }

        void sync(SeekBarConfig config, int value) {
            label.setText(SeekBarPreference.formatLabel(value, config));
            seekBar.setProgress(SeekBarPreference.valueToProgress(config, value));
        }
    }

    private static OffsetRow addOffsetSection(Context context, LinearLayout container,
                                             String title, String summary,
                                             SeekBarConfig config, int initial,
                                             java.util.function.IntConsumer onChanged) {
        container.addView(CustomDialog.createSectionTitle(context, title));
        TextView summaryView = CustomDialog.createSecondaryText(context, summary, 12f);
        summaryView.setPadding(Dim.dp2, 0, Dim.dp2, Dim.dp6);
        container.addView(summaryView);

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView currentLabel = CustomDialog.createText(
                context, SeekBarPreference.formatLabel(initial, config), 14);
        row.addView(currentLabel, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        SeekBar seekBar = SeekBarPreference.createSlider(context, config, initial);
        seekBar.setContentDescription(title);
        LinearLayout.LayoutParams seekLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        seekLp.setMarginStart(Dim.dp8);
        seekLp.setMarginEnd(Dim.dp8);
        seekLp.topMargin = Dim.dp8;
        seekLp.bottomMargin = Dim.dp8;
        row.addView(seekBar, seekLp);

        TextView maxLabel = CustomDialog.createText(
                context, SeekBarPreference.formatLabel(config.max(), config), 14);
        row.addView(maxLabel, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        container.addView(row, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        seekBar.setOnSeekBarChangeListener((SliderMoved) (bar, progress, fromUser) -> {
            int value = SeekBarPreference.progressToValue(config, progress);
            currentLabel.setText(SeekBarPreference.formatLabel(value, config));
            if (fromUser) {
                onChanged.accept(value);
            }
        });
        return new OffsetRow(currentLabel, seekBar);
    }
}
