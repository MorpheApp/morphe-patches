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

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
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

    private static final int MAX_PERCENT = 100;
    private static final int VOLUME_STEP = 5;
    private static final int SLIDER_MAX = MAX_PERCENT / VOLUME_STEP;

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

            // YouTube shows its own mute button to some accounts; keep ours visible when audio
            // mixer mode is enabled since YouTube's mute button cannot open the audio popup.
            overlayButtonRef = new WeakReference<>(PlayerOverlayButton.addButton(
                    controlsView,
                    getIconName(),
                    () -> Settings.MUTE_VIDEO_BUTTON_AUDIO_MIXER.get()
                            || PlayerOverlayButton.getShownMuteButton() == null,
                    MuteVideoButton::onButtonClick,
                    MuteVideoButton::onButtonLongClick
            ));
        } catch (Exception ex) {
            Logger.printException(() -> "initializeButton failure", ex);
        }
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
        if (!PlayerVolumePatch.isMuted() && PlayerVolumePatch.getUserVolume() == 1.0f) return;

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
            final boolean hasMusicReduction = ReduceBackgroundMusicPatch.isPatchIncluded();

            SheetBottomDialog.DraggableLinearLayout mainLayout =
                    SheetBottomDialog.createMainLayout(context, LegacyPlayerControlButton.getDialogBackgroundColor());

            LinearLayout contentLayout = new LinearLayout(context);
            contentLayout.setOrientation(LinearLayout.VERTICAL);
            contentLayout.setPadding(Dim.dp16, 0, Dim.dp16, Dim.dp16);

            TextView titleView = new TextView(context);
            titleView.setText(str("morphe_audio_mixer_dialog_title"));
            titleView.setTextColor(foregroundColor);
            titleView.setTextSize(16);
            titleView.setTypeface(Typeface.DEFAULT_BOLD);
            titleView.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            titleParams.setMargins(0, Dim.dp20, 0, Dim.dp16);
            titleView.setLayoutParams(titleParams);
            contentLayout.addView(titleView);

            // Video audio level controls.
            final int initialVideoPercent = Math.round(PlayerVolumePatch.getUserVolume() * MAX_PERCENT);
            TextView videoValueView = createValueLabel(context, foregroundColor, formatPercent(initialVideoPercent));
            contentLayout.addView(createSectionHeader(
                    context, str("morphe_audio_mixer_video_audio_label"), videoValueView, foregroundColor));

            SeekBar videoSlider = createStyledSeekBar(context, foregroundColor, initialVideoPercent);
            Button videoMinusButton = CustomPlaybackSpeedPatch.createStyledButton(context, false);
            Button videoPlusButton = CustomPlaybackSpeedPatch.createStyledButton(context, true);
            contentLayout.addView(createSliderRow(context, videoMinusButton, videoSlider, videoPlusButton));

            // Background music level controls (shown when Reduce background music patch is included).
            SeekBar musicSlider = null;
            TextView musicValueView = null;
            if (hasMusicReduction) {
                final int initialMusicPercent = getEffectiveMusicPercent();
                musicValueView = createValueLabel(context, foregroundColor, formatPercent(initialMusicPercent));
                contentLayout.addView(createSectionHeader(
                        context, str("morphe_audio_mixer_background_music_label"), musicValueView, foregroundColor));

                musicSlider = createStyledSeekBar(context, foregroundColor, initialMusicPercent);
                Button musicMinusButton = CustomPlaybackSpeedPatch.createStyledButton(context, false);
                Button musicPlusButton = CustomPlaybackSpeedPatch.createStyledButton(context, true);
                contentLayout.addView(createSliderRow(context, musicMinusButton, musicSlider, musicPlusButton));

                SeekBar activeMusicSlider = musicSlider;
                TextView activeMusicValueView = musicValueView;
                activeMusicSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                        if (!fromUser) return;
                        applyMusicPercent(progress * VOLUME_STEP, activeMusicValueView);
                    }

                    @Override
                    public void onStartTrackingTouch(SeekBar seekBar) {}

                    @Override
                    public void onStopTrackingTouch(SeekBar seekBar) {}
                });

                musicMinusButton.setOnClickListener(v -> {
                    final int next = Math.max(0, getEffectiveMusicPercent() - VOLUME_STEP);
                    activeMusicSlider.setProgress(percentToProgress(next));
                    applyMusicPercent(next, activeMusicValueView);
                });
                musicPlusButton.setOnClickListener(v -> {
                    final int next = Math.min(MAX_PERCENT, getEffectiveMusicPercent() + VOLUME_STEP);
                    activeMusicSlider.setProgress(percentToProgress(next));
                    applyMusicPercent(next, activeMusicValueView);
                });
            }

            // Bottom action buttons: Mute/Unmute and Reset.
            Button[] muteButtonHolder = new Button[1];
            Button muteButton = CustomDialog.createButton(context, getMuteButtonLabel(), () -> {
                toggleMute();
                final int currentVideoPercent = Math.round(PlayerVolumePatch.getUserVolume() * MAX_PERCENT);
                videoSlider.setProgress(percentToProgress(currentVideoPercent));
                videoValueView.setText(formatPercent(currentVideoPercent));
                if (muteButtonHolder[0] != null) {
                    muteButtonHolder[0].setText(getMuteButtonLabel());
                }
            });
            muteButtonHolder[0] = muteButton;

            SeekBar resetMusicSlider = musicSlider;
            TextView resetMusicValueView = musicValueView;
            Button resetButton = CustomDialog.createButton(context, str("morphe_settings_reset"), () -> {
                PlayerVolumePatch.resetUserVolume();
                updateButtonIcon();
                videoSlider.setProgress(SLIDER_MAX);
                videoValueView.setText(formatPercent(MAX_PERCENT));
                muteButton.setText(getMuteButtonLabel());
                if (hasMusicReduction && resetMusicSlider != null && resetMusicValueView != null) {
                    resetMusicSlider.setProgress(SLIDER_MAX);
                    applyMusicPercent(MAX_PERCENT, resetMusicValueView);
                }
            });

            videoSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (!fromUser) return;
                    applyVideoPercent(progress * VOLUME_STEP, videoValueView, muteButton);
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {}

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {}
            });

            videoMinusButton.setOnClickListener(v -> {
                final int current = Math.round(PlayerVolumePatch.getUserVolume() * MAX_PERCENT);
                final int next = Math.max(0, current - VOLUME_STEP);
                videoSlider.setProgress(percentToProgress(next));
                applyVideoPercent(next, videoValueView, muteButton);
            });
            videoPlusButton.setOnClickListener(v -> {
                final int current = Math.round(PlayerVolumePatch.getUserVolume() * MAX_PERCENT);
                final int next = Math.min(MAX_PERCENT, current + VOLUME_STEP);
                videoSlider.setProgress(percentToProgress(next));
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
        final int clamped = clampPercent(percent);
        PlayerVolumePatch.setUserVolume(clamped / (float) MAX_PERCENT);
        valueView.setText(formatPercent(clamped));
        muteButton.setText(getMuteButtonLabel());
        updateButtonIcon();
    }

    private static void applyMusicPercent(int percent, TextView valueView) {
        final int clamped = clampPercent(percent);
        Settings.BACKGROUND_MUSIC_VOLUME.save(clamped);
        Settings.REDUCE_BACKGROUND_MUSIC.save(clamped < MAX_PERCENT);
        valueView.setText(formatPercent(clamped));
    }

    private static int getEffectiveMusicPercent() {
        if (!Settings.REDUCE_BACKGROUND_MUSIC.get()) {
            return MAX_PERCENT;
        }
        return clampPercent(Settings.BACKGROUND_MUSIC_VOLUME.get());
    }

    private static int clampPercent(int percent) {
        if (percent <= 0) return 0;
        return Math.min(MAX_PERCENT, percent);
    }

    private static int percentToProgress(int percent) {
        return Math.round(clampPercent(percent) / (float) VOLUME_STEP);
    }

    private static String formatPercent(int percent) {
        return percent + "%";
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
        valueView.setTextSize(14);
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
        labelView.setTextSize(14);
        labelView.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        header.addView(labelView);
        header.addView(valueView);
        return header;
    }

    private static SeekBar createStyledSeekBar(Context context, int foregroundColor, int initialPercent) {
        SeekBar slider = new SeekBar(context);
        slider.setMax(SLIDER_MAX);
        slider.setProgress(percentToProgress(initialPercent));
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
