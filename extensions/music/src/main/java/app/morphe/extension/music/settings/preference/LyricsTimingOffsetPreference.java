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
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import app.morphe.extension.music.patches.lyrics.LyricsManager;
import app.morphe.extension.music.patches.lyrics.derive.LyricsOutputDevice;
import app.morphe.extension.music.patches.lyrics.derive.LyricsOutputDeviceMonitor;
import app.morphe.extension.music.patches.lyrics.storage.LyricsDeviceOffsetStore;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.settings.preference.SeekBarPreference.SeekBarConfig;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SliderMoved;

/** Opens a dialog with the timing offsets of all songs, of the Miniplayer and of the audio output. */
@SuppressWarnings({"unused", "deprecation"})
public final class LyricsTimingOffsetPreference extends Preference {

    /** The offset of an audio output is not a setting. Only the range of this is used. */
    private static final SeekBarConfig DEVICE_CONFIG = new SeekBarConfig(null,
            -LyricsDeviceOffsetStore.MAX_OFFSET_MS, LyricsDeviceOffsetStore.MAX_OFFSET_MS, 100, "ms");

    public LyricsTimingOffsetPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        updateSummary();
    }

    private void updateSummary() {
        LyricsOutputDevice device = LyricsOutputDeviceMonitor.getCurrent();
        String summary = Settings.LYRICS_OFFSET_MS.get() + "ms · "
                + Settings.LYRICS_MINI_NEXT_OFFSET_MS.get() + "ms";
        if (device != null) {
            summary += " · " + device.label() + " " + LyricsDeviceOffsetStore.get(device) + "ms";
        }
        setSummary(summary);
    }

    @Override
    protected void onBindView(View view) {
        updateSummary();
        super.onBindView(view);
    }

    @Override
    protected void onClick() {
        Context context = getContext();
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);

        OffsetRow globalRow = new OffsetRow(content,
                str("morphe_music_lyrics_offset_ms_title"),
                str("morphe_music_lyrics_offset_ms_summary"),
                SeekBarPreference.configFor(Settings.LYRICS_OFFSET_MS),
                Settings.LYRICS_OFFSET_MS.get());
        OffsetRow miniRow = new OffsetRow(content,
                str("morphe_music_lyrics_mini_next_offset_ms_title"),
                str("morphe_music_lyrics_mini_next_offset_ms_summary"),
                SeekBarPreference.configFor(Settings.LYRICS_MINI_NEXT_OFFSET_MS),
                Settings.LYRICS_MINI_NEXT_OFFSET_MS.get());

        // The offset is saved for the device that is shown, even if the output changes meanwhile.
        LyricsOutputDevice device = LyricsOutputDeviceMonitor.getCurrent();
        OffsetRow deviceRow = new OffsetRow(content,
                str("morphe_music_lyrics_device_offset_title"),
                (device == null
                        ? str("morphe_music_lyrics_device_offset_none")
                        : str("morphe_music_lyrics_device_offset_summary", device.label()))
                        + "\n" + str("morphe_music_lyrics_device_offset_hint"),
                DEVICE_CONFIG,
                device == null ? 0 : LyricsDeviceOffsetStore.get(device));
        CustomDialog.setEnabled(deviceRow.slider, device != null);

        TextView hint = CustomDialog.createSecondaryText(
                context, str("morphe_music_lyrics_timing_offset_hint"), 12);
        hint.setPadding(0, Dim.dp12, 0, 0);
        content.addView(hint);

        new CustomDialog.Builder(context)
                .setTitle(getTitle())
                .addScrollableContent(content)
                .setOkButton(str("morphe_settings_save"), () -> {
                    Settings.LYRICS_OFFSET_MS.save(globalRow.value());
                    Settings.LYRICS_MINI_NEXT_OFFSET_MS.save(miniRow.value());
                    if (device != null) {
                        LyricsManager.getInstance().setDeviceOffsetMs(device, deviceRow.value());
                    }
                    updateSummary();
                })
                .setCancelButton()
                .setNeutralButton(str("morphe_settings_reset"), () -> {
                    globalRow.setValue(Settings.LYRICS_OFFSET_MS.defaultValue);
                    miniRow.setValue(Settings.LYRICS_MINI_NEXT_OFFSET_MS.defaultValue);
                    deviceRow.setValue(0);
                })
                .keepOpenOnNeutralClick()
                .show();
    }

    private static final class OffsetRow {
        final SeekBar slider;
        private final SeekBarConfig config;

        OffsetRow(LinearLayout parent, String title, String summary, SeekBarConfig config, int value) {
            this.config = config;
            Context context = parent.getContext();
            parent.addView(CustomDialog.createSectionTitle(context, title));
            parent.addView(CustomDialog.createSecondaryText(context, summary, 12));

            LinearLayout row = new LinearLayout(context);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, Dim.dp8, 0, Dim.dp8);

            slider = SeekBarPreference.createSlider(context, config, value);
            slider.setContentDescription(title);
            row.addView(slider, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

            TextView valueView = CustomDialog.createText(
                    context, SeekBarPreference.formatLabel(value, config), 14);
            valueView.setMinWidth(Dim.dp(56));
            valueView.setGravity(Gravity.END);
            row.addView(valueView);
            parent.addView(row);

            slider.setOnSeekBarChangeListener((SliderMoved) (bar, progress, fromUser) ->
                    valueView.setText(SeekBarPreference.formatLabel(value(), config)));
        }

        int value() {
            return SeekBarPreference.progressToValue(config, slider.getProgress());
        }

        void setValue(int value) {
            slider.setProgress(SeekBarPreference.valueToProgress(config, value));
        }
    }
}
