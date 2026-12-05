/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2624
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.videoplayer;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.settings.preference.SeekBarPreference.SeekBarConfig;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;
import app.morphe.extension.youtube.patches.LegacyPlayerControlsPatch;
import app.morphe.extension.youtube.patches.PlayerVolumePatch;
import app.morphe.extension.youtube.patches.audio.ReduceBackgroundMusicPatch;
import app.morphe.extension.youtube.patches.playback.speed.CustomPlaybackSpeedPatch;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PipDismissHelper;

@SuppressWarnings("unused")
public class MuteVideoButton {

    private static final int VIDEO_VOLUME_MIN = 0;
    private static final int VIDEO_VOLUME_MAX = 100;
    private static final int VIDEO_VOLUME_STEP = 5;
    private static final int VIDEO_SLIDER_MAX =
            (VIDEO_VOLUME_MAX - VIDEO_VOLUME_MIN) / VIDEO_VOLUME_STEP;
    private static final float FULL_VOLUME = 1.0f;
    private static final int TITLE_TEXT_SIZE_SP = 16;
    private static final int LABEL_TEXT_SIZE_SP = 14;

    @Nullable
    private static LegacyPlayerControlButton legacy;

    private static WeakReference<ImageView> overlayButtonRef = new WeakReference<>(null);

    /**
     * Injection point.
     */
    public static void initializeButton(View controlsView) {
        try {
            if (LegacyPlayerControlsPatch.RESTORE_OLD_PLAYER_BUTTONS
                    || !Settings.MUTE_VIDEO_BUTTON.get()) {
                return;
            }

            // YouTube shows its own mute button to some accounts; PlayerOverlayButton.getShownMuteButton()
            // hides it while audio controls popup mode is active so both never appear together.
            overlayButtonRef = new WeakReference<>(PlayerOverlayButton.addButton(
                    controlsView,
                    getIconName(),
                    () -> PlayerOverlayButton.getShownMuteButton() == null,
                    MuteVideoButton::onButtonClick,
                    MuteVideoButton::onButtonLongClick
            ));
        } catch (Exception ex) {
            Logger.printException(() -> "initializeButton failure", ex);
        }
    }

    static boolean replacesNativeMuteButton() {
        return overlayButtonRef.get() != null && Settings.MUTE_VIDEO_BUTTON_AUDIO_MIXER.get();
    }

    /**
     * Injection point.
     */
    public static void initializeLegacyButton(View controlsView) {
        try {
            if (!LegacyPlayerControlsPatch.RESTORE_OLD_PLAYER_BUTTONS) {
                return;
            }

            legacy = new LegacyPlayerControlButton(
                    controlsView,
                    "morphe_mute_video_button",
                    null,
                    getIconName(),
                    Settings.MUTE_VIDEO_BUTTON,
                    MuteVideoButton::onButtonClick,
                    MuteVideoButton::onButtonLongClick
            );
        } catch (Exception ex) {
            Logger.printException(() -> "initializeLegacyButton failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * Video mute and per-video volume are not persisted, since forgotten silence looks like broken audio.
     */
    public static void resetMuteButton() {
        if (!PlayerVolumePatch.isMuted() && PlayerVolumePatch.getUserVolume() == FULL_VOLUME) return;

        Utils.runOnMainThread(() -> {
            try {
                PlayerVolumePatch.resetUserVolume();
                updateButtonIcon();
            } catch (Exception ex) {
                Logger.printException(() -> "resetMuteButton failure", ex);
            }
        });
    }

    private static void onButtonClick(View view) {
        if (Settings.MUTE_VIDEO_BUTTON_AUDIO_MIXER.get()) {
            showAudioMixerDialog(view.getContext());
        } else {
            toggleMute();
        }
    }

    private static boolean onButtonLongClick(View view) {
        if (!Settings.MUTE_VIDEO_BUTTON_AUDIO_MIXER.get()) {
            return false;
        }
        toggleMute();
        return true;
    }

    private static void toggleMute() {
        try {
            PlayerVolumePatch.setMuted(!PlayerVolumePatch.isMuted());
            updateButtonIcon();
        } catch (Exception ex) {
            Logger.printException(() -> "toggleMute failure", ex);
        }
    }

    private static void showAudioMixerDialog(Context context) {
        try {
            final int foregroundColor = ThemeUtils.getAppForegroundColor();
            SeekBarConfig musicConfig = ReduceBackgroundMusicPatch.isPatchIncluded()
                    ? SeekBarPreference.configFor(Settings.BACKGROUND_MUSIC_VOLUME)
                    : null;

            SheetBottomDialog.DraggableLinearLayout mainLayout =
                    SheetBottomDialog.createMainLayout(context, LegacyPlayerControlButton.getDialogBackgroundColor());

            LinearLayout contentLayout = new LinearLayout(context);
            contentLayout.setOrientation(LinearLayout.VERTICAL);
            contentLayout.setPadding(Dim.dp16, 0, Dim.dp16, Dim.dp16);

            TextView titleView = new TextView(context);
            titleView.setText(str("morphe_audio_mixer_dialog_title"));
            titleView.setTextColor(foregroundColor);
            titleView.setTextSize(TITLE_TEXT_SIZE_SP);
            titleView.setTypeface(Typeface.DEFAULT_BOLD);
            titleView.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            titleParams.setMargins(0, Dim.dp20, 0, Dim.dp16);
            titleView.setLayoutParams(titleParams);
            contentLayout.addView(titleView);

            // Video audio level controls.
            final int initialVideoPercent = getCurrentVideoPercent();
            TextView videoValueView = createValueLabel(
                    context, foregroundColor, formatVideoPercent(initialVideoPercent));
            contentLayout.addView(createSectionHeader(
                    context, str("morphe_audio_mixer_video_audio_label"), videoValueView, foregroundColor));

            SeekBar videoSlider = createStyledSeekBar(
                    context, foregroundColor, VIDEO_SLIDER_MAX, videoPercentToProgress(initialVideoPercent));
            Button videoMinusButton = CustomPlaybackSpeedPatch.createStyledButton(context, false);
            Button videoPlusButton = CustomPlaybackSpeedPatch.createStyledButton(context, true);
            contentLayout.addView(createSliderRow(context, videoMinusButton, videoSlider, videoPlusButton));

            // Background music level controls (shown when Reduce background music patch is included).
            SeekBar musicSlider = null;
            TextView musicValueView = null;
            if (musicConfig != null) {
                final int initialMusicPercent = getEffectiveMusicPercent(musicConfig);
                musicValueView = createValueLabel(
                        context, foregroundColor, SeekBarPreference.formatLabel(initialMusicPercent, musicConfig));
                contentLayout.addView(createSectionHeader(
                        context, str("morphe_audio_mixer_background_music_label"), musicValueView, foregroundColor));

                final int musicSliderMax = (musicConfig.max() - musicConfig.min()) / musicConfig.step();
                musicSlider = createStyledSeekBar(
                        context, foregroundColor, musicSliderMax,
                        SeekBarPreference.valueToProgress(musicConfig, initialMusicPercent));
                Button musicMinusButton = CustomPlaybackSpeedPatch.createStyledButton(context, false);
                Button musicPlusButton = CustomPlaybackSpeedPatch.createStyledButton(context, true);
                contentLayout.addView(createSliderRow(context, musicMinusButton, musicSlider, musicPlusButton));

                SeekBar activeMusicSlider = musicSlider;
                TextView activeMusicValueView = musicValueView;
                activeMusicSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                        if (!fromUser) return;
                        applyMusicPercent(
                                SeekBarPreference.progressToValue(musicConfig, progress),
                                musicConfig,
                                activeMusicValueView
                        );
                    }

                    @Override
                    public void onStartTrackingTouch(SeekBar seekBar) {}

                    @Override
                    public void onStopTrackingTouch(SeekBar seekBar) {}
                });

                musicMinusButton.setOnClickListener(v -> {
                    final int next = Math.max(
                            musicConfig.min(),
                            getEffectiveMusicPercent(musicConfig) - musicConfig.step()
                    );
                    activeMusicSlider.setProgress(SeekBarPreference.valueToProgress(musicConfig, next));
                    applyMusicPercent(next, musicConfig, activeMusicValueView);
                });
                musicPlusButton.setOnClickListener(v -> {
                    final int next = Math.min(
                            musicConfig.max(),
                            getEffectiveMusicPercent(musicConfig) + musicConfig.step()
                    );
                    activeMusicSlider.setProgress(SeekBarPreference.valueToProgress(musicConfig, next));
                    applyMusicPercent(next, musicConfig, activeMusicValueView);
                });
            }

            // Bottom action buttons: Mute/Unmute and Reset.
            Button muteButton = CustomDialog.createButton(context, getMuteButtonLabel(), null);
            muteButton.setOnClickListener(v -> {
                toggleMute();
                final int currentVideoPercent = getCurrentVideoPercent();
                videoSlider.setProgress(videoPercentToProgress(currentVideoPercent));
                videoValueView.setText(formatVideoPercent(currentVideoPercent));
                muteButton.setText(getMuteButtonLabel());
            });

            SeekBar resetMusicSlider = musicSlider;
            TextView resetMusicValueView = musicValueView;
            Button resetButton = CustomDialog.createButton(context, str("morphe_settings_reset"), () -> {
                PlayerVolumePatch.resetUserVolume();
                updateButtonIcon();
                videoSlider.setProgress(VIDEO_SLIDER_MAX);
                videoValueView.setText(formatVideoPercent(VIDEO_VOLUME_MAX));
                muteButton.setText(getMuteButtonLabel());
                if (musicConfig != null && resetMusicSlider != null && resetMusicValueView != null) {
                    resetMusicSlider.setProgress(
                            SeekBarPreference.valueToProgress(musicConfig, musicConfig.max()));
                    applyMusicPercent(musicConfig.max(), musicConfig, resetMusicValueView);
                }
            });

            videoSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (!fromUser) return;
                    applyVideoPercent(
                            VIDEO_VOLUME_MIN + progress * VIDEO_VOLUME_STEP, videoValueView, muteButton);
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {}

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {}
            });

            videoMinusButton.setOnClickListener(v -> {
                final int next = Math.max(VIDEO_VOLUME_MIN, getCurrentVideoPercent() - VIDEO_VOLUME_STEP);
                videoSlider.setProgress(videoPercentToProgress(next));
                applyVideoPercent(next, videoValueView, muteButton);
            });
            videoPlusButton.setOnClickListener(v -> {
                final int next = Math.min(VIDEO_VOLUME_MAX, getCurrentVideoPercent() + VIDEO_VOLUME_STEP);
                videoSlider.setProgress(videoPercentToProgress(next));
                applyVideoPercent(next, videoValueView, muteButton);
            });

            LinearLayout buttonRow = CustomDialog.createButtonRow(context, muteButton, resetButton);
            LinearLayout.LayoutParams buttonRowParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            buttonRowParams.setMargins(0, Dim.dp8, 0, 0);
            buttonRow.setLayoutParams(buttonRowParams);
            contentLayout.addView(buttonRow);

            mainLayout.addView(contentLayout);

            SheetBottomDialog.SlideDialog dialog = SheetBottomDialog.createSlideDialog(
                    context, mainLayout, LegacyPlayerControlButton.fadeInDuration);
            dialog.setOnDismissListener(d -> updateButtonIcon());
            PipDismissHelper.dismissOnPip(dialog);
            dialog.show();
        } catch (Exception ex) {
            Logger.printException(() -> "showAudioMixerDialog failure", ex);
        }
    }

    private static void applyVideoPercent(int percent, TextView valueView, Button muteButton) {
        final int clamped = clampVideoPercent(percent);
        PlayerVolumePatch.setUserVolume(clamped / (float) VIDEO_VOLUME_MAX);
        valueView.setText(formatVideoPercent(clamped));
        muteButton.setText(getMuteButtonLabel());
        updateButtonIcon();
    }

    private static void applyMusicPercent(int percent, SeekBarConfig config, TextView valueView) {
        final int clamped = Math.max(config.min(), Math.min(config.max(), percent));
        if (clamped >= config.max()) {
            // Keep the Settings reduction level intact if the user toggles the master switch later.
            Settings.REDUCE_BACKGROUND_MUSIC.save(false);
        } else {
            Settings.BACKGROUND_MUSIC_VOLUME.save(clamped);
            Settings.REDUCE_BACKGROUND_MUSIC.save(true);
        }
        valueView.setText(SeekBarPreference.formatLabel(clamped, config));
    }

    private static int getEffectiveMusicPercent(SeekBarConfig config) {
        if (!Settings.REDUCE_BACKGROUND_MUSIC.get()) {
            return config.max();
        }
        return SeekBarPreference.clampToRange(Settings.BACKGROUND_MUSIC_VOLUME);
    }

    private static int getCurrentVideoPercent() {
        return Math.round(PlayerVolumePatch.getUserVolume() * VIDEO_VOLUME_MAX);
    }

    private static int clampVideoPercent(int percent) {
        return Math.max(VIDEO_VOLUME_MIN, Math.min(VIDEO_VOLUME_MAX, percent));
    }

    private static int videoPercentToProgress(int percent) {
        return (clampVideoPercent(percent) - VIDEO_VOLUME_MIN) / VIDEO_VOLUME_STEP;
    }

    private static String formatVideoPercent(int percent) {
        return String.format(Locale.ROOT, "%d%%", percent);
    }

    private static String getMuteButtonLabel() {
        return str(PlayerVolumePatch.isMuted()
                ? "morphe_audio_mixer_unmute_button"
                : "morphe_audio_mixer_mute_button");
    }

    private static TextView createValueLabel(Context context, int foregroundColor, String text) {
        TextView valueView = new TextView(context);
        valueView.setText(text);
        valueView.setTextColor(foregroundColor);
        valueView.setTextSize(LABEL_TEXT_SIZE_SP);
        valueView.setTypeface(Typeface.DEFAULT_BOLD);
        return valueView;
    }

    private static LinearLayout createSectionHeader(Context context, String label,
                                                    TextView valueView, int foregroundColor) {
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView labelView = new TextView(context);
        labelView.setText(label);
        labelView.setTextColor(foregroundColor);
        labelView.setTextSize(LABEL_TEXT_SIZE_SP);
        labelView.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        header.addView(labelView);
        header.addView(valueView);
        return header;
    }

    private static SeekBar createStyledSeekBar(Context context, int foregroundColor,
                                               int maxProgress, int initialProgress) {
        SeekBar slider = new SeekBar(context);
        slider.setMax(maxProgress);
        slider.setProgress(initialProgress);
        slider.getProgressDrawable().setColorFilter(
                new PorterDuffColorFilter(foregroundColor, PorterDuff.Mode.SRC_IN));
        slider.getThumb().setColorFilter(
                new PorterDuffColorFilter(foregroundColor, PorterDuff.Mode.SRC_IN));
        slider.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        return slider;
    }

    private static LinearLayout createSliderRow(Context context, Button minusButton,
                                                SeekBar slider, Button plusButton) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, Dim.dp8, 0, Dim.dp16);
        row.setLayoutParams(params);
        row.addView(minusButton);
        row.addView(slider);
        row.addView(plusButton);
        return row;
    }

    private static void updateButtonIcon() {
        Utils.verifyOnMainThread();

        final int icon = PlayerIcons.id(getIconBaseName());

        ImageView overlayButton = overlayButtonRef.get();
        if (overlayButton != null) {
            overlayButton.setImageResource(icon);
        }

        if (legacy != null) {
            legacy.setIcon(icon);
        }
    }

    private static String getIconName() {
        return PlayerIcons.name(getIconBaseName());
    }

    private static String getIconBaseName() {
        return PlayerVolumePatch.isMuted()
                ? "morphe_mute_video_button_on"
                : "morphe_mute_video_button_off";
    }
}
