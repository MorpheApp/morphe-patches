/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7062
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.animation.ValueAnimator;
import android.content.Context;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.Interpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.ChoiceGroup;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;
import app.morphe.extension.shared.ui.SheetBottomDialog.SlideDialog;
import app.morphe.extension.shared.ui.SliderMoved;
import app.morphe.extension.shared.ui.ViewAnimations;

/**
 * Page that fills the screen: a title bar, the spectrogram, and the playback buttons or the
 * settings below it. Settings apply while they are changed.
 */
final class SpectrogramScreen {
    private static final int BUTTONS_HEIGHT_DP = 104;
    private static final int SETTINGS_HEIGHT_PERCENT = 42;
    private static final int PANEL_ANIMATION_MILLIS = 280;
    private static final Interpolator PANEL_INTERPOLATOR = new DecelerateInterpolator(2);

    private static final int SKIP_BUTTON_DP = 64;
    private static final int PLAY_BUTTON_DP = 68;
    private static final int PLAY_BUTTON_PADDING_DP = 18;

    /** The slider goes from hiding quiet sounds to boosting them, and the setting is the quietest shown sound. */
    private static final int QUIET_SOUNDS_HIDDEN_DB = -50;
    private static final int QUIET_SOUNDS_MAX = 60;
    private static final int QUIET_SOUNDS_NORMAL = 20;
    private static final int QUIET_SOUNDS_BOOSTED = 45;

    /** Further ahead than this, there is often no audio to draw yet. */
    private static final int MIN_SYNC_MILLIS = -250;
    private static final int MAX_SYNC_MILLIS = 500;
    private static final int SYNC_STEP_MILLIS = 50;

    private static final List<Setting<?>> PAGE_SETTINGS = List.of(
            Settings.SPECTROGRAM_MIN_HZ,
            Settings.SPECTROGRAM_MAX_HZ,
            Settings.SPECTROGRAM_SECONDS,
            Settings.SPECTROGRAM_COLORS,
            Settings.SPECTROGRAM_LOGARITHMIC,
            Settings.SPECTROGRAM_QUALITY,
            Settings.SPECTROGRAM_FLOOR,
            Settings.SPECTROGRAM_SYNC
    );

    private final Context context;
    private final SpectrogramView picture;
    private final FrameLayout panel;
    private final View playbackButtons;
    private final ScrollView settings;

    static void show(Context context) {
        new SpectrogramScreen(context).show();
    }

    private SpectrogramScreen(Context context) {
        this.context = context;
        picture = new SpectrogramView(context);
        playbackButtons = createPlaybackButtons();
        settings = new ScrollView(context);
        settings.setVisibility(View.GONE);
        settings.addView(createSettings());
        panel = new FrameLayout(context);
        panel.addView(playbackButtons, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, Dim.dp(BUTTONS_HEIGHT_DP)));
        panel.addView(settings);
    }

    private void show() {
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(ThemeUtils.getAppBackgroundColor());
        page.setFitsSystemWindows(true);
        SlideDialog dialog = SheetBottomDialog.createFullScreenSlideDialog(context, page);

        LinearLayout titleBar = new LinearLayout(context);
        titleBar.setGravity(Gravity.CENTER_VERTICAL);
        titleBar.setPadding(Dim.dp8, Dim.dp4, Dim.dp8, Dim.dp4);
        titleBar.addView(createIconButton(SpectrogramIcon.Type.CLOSE, str("morphe_settings_close"), dialog::dismiss),
                new LinearLayout.LayoutParams(Dim.dp48, Dim.dp48));
        titleBar.addView(SheetBottomDialog.createTitle(context, str("morphe_music_spectrogram_title")),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        titleBar.addView(createIconButton(SpectrogramIcon.Type.SETTINGS,
                        str("morphe_music_spectrogram_settings"), this::toggleSettings),
                new LinearLayout.LayoutParams(Dim.dp48, Dim.dp48));
        page.addView(titleBar);

        LinearLayout.LayoutParams pictureParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1);
        pictureParams.setMargins(Dim.dp12, 0, Dim.dp12, Dim.dp8);
        page.addView(picture, pictureParams);
        page.addView(panel, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Dim.dp(BUTTONS_HEIGHT_DP)));

        dialog.show();
    }

    /**
     * Shows the settings in place of the playback buttons, or the other way around.
     */
    private void toggleSettings() {
        final boolean showSettings = settings.getVisibility() != View.VISIBLE;
        final int height = showSettings
                ? Dim.pctHeight(SETTINGS_HEIGHT_PERCENT)
                : Dim.dp(BUTTONS_HEIGHT_DP);
        ValueAnimator animator = ValueAnimator.ofInt(panel.getHeight(), height);
        animator.addUpdateListener(animation -> {
            ViewGroup.LayoutParams params = panel.getLayoutParams();
            params.height = (int) animation.getAnimatedValue();
            panel.setLayoutParams(params);
        });
        animator.setDuration(PANEL_ANIMATION_MILLIS);
        animator.setInterpolator(PANEL_INTERPOLATOR);
        animator.start();

        View shown = showSettings ? settings : playbackButtons;
        settings.setVisibility(showSettings ? View.VISIBLE : View.GONE);
        playbackButtons.setVisibility(showSettings ? View.GONE : View.VISIBLE);
        shown.setAlpha(0);
        shown.setTranslationY(Dim.dp24);
        shown.animate()
                .alpha(1)
                .translationY(0)
                .setDuration(PANEL_ANIMATION_MILLIS)
                .setInterpolator(PANEL_INTERPOLATOR);
    }

    private ImageView createIconButton(SpectrogramIcon.Type type, String description, Runnable onClick) {
        ImageView button = new ImageView(context);
        button.setImageDrawable(new SpectrogramIcon(type));
        button.setColorFilter(ThemeUtils.getAppForegroundColor());
        button.setPadding(Dim.dp12, Dim.dp12, Dim.dp12, Dim.dp12);
        button.setContentDescription(description);
        button.setOnClickListener(view -> onClick.run());
        ViewAnimations.applyPressEffect(button);
        return button;
    }

    // region Playback buttons.

    private View createPlaybackButtons() {
        SpectrogramIcon playIcon = new SpectrogramIcon(SpectrogramIcon.Type.PLAY);
        ImageView play = createIconButton(SpectrogramIcon.Type.PLAY, str("accessibility_play"),
                () -> control(controller -> {
                    if (isPlaying(controller.getPlaybackState())) {
                        controller.getTransportControls().pause();
                    } else {
                        controller.getTransportControls().play();
                    }
                }));
        play.setImageDrawable(playIcon);
        play.setColorFilter(ThemeUtils.getAppBackgroundColor());
        final int padding = Dim.dp(PLAY_BUTTON_PADDING_DP);
        play.setPadding(padding, padding, padding, padding);
        play.setBackground(CustomDialog.createRoundedBackground(
                PLAY_BUTTON_DP / 2, ThemeUtils.getAppForegroundColor()));
        showPlaybackState(play, playIcon);

        final int skipSize = Dim.dp(SKIP_BUTTON_DP);
        final int playSize = Dim.dp(PLAY_BUTTON_DP);
        LinearLayout.LayoutParams playParams = new LinearLayout.LayoutParams(playSize, playSize);
        playParams.setMargins(Dim.dp32, 0, Dim.dp32, 0);

        LinearLayout buttons = new LinearLayout(context);
        buttons.setGravity(Gravity.CENTER);
        buttons.addView(createIconButton(SpectrogramIcon.Type.PREVIOUS, str("accessibility_previous"),
                        () -> control(controller -> controller.getTransportControls().skipToPrevious())),
                new LinearLayout.LayoutParams(skipSize, skipSize));
        buttons.addView(play, playParams);
        buttons.addView(createIconButton(SpectrogramIcon.Type.NEXT, str("accessibility_next"),
                        () -> control(controller -> controller.getTransportControls().skipToNext())),
                new LinearLayout.LayoutParams(skipSize, skipSize));
        return buttons;
    }

    private static void control(Consumer<MediaController> action) {
        MediaController controller = SpectrogramPatch.getMediaController();
        if (controller == null) {
            Logger.printDebug(() -> "No media session to control");
            return;
        }
        action.accept(controller);
    }

    /**
     * Updates the play button while it is shown, since the playback can also change from
     * a headset or at the end of a song.
     */
    private static void showPlaybackState(ImageView play, SpectrogramIcon icon) {
        MediaController controller = SpectrogramPatch.getMediaController();
        if (controller == null) return;

        MediaController.Callback callback = new MediaController.Callback() {
            @Override
            public void onPlaybackStateChanged(@Nullable PlaybackState state) {
                final boolean isPlaying = isPlaying(state);
                icon.setType(isPlaying ? SpectrogramIcon.Type.PAUSE : SpectrogramIcon.Type.PLAY);
                play.setContentDescription(str(isPlaying ? "accessibility_pause" : "accessibility_play"));
            }
        };
        play.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View view) {
                controller.registerCallback(callback);
                callback.onPlaybackStateChanged(controller.getPlaybackState());
            }

            @Override
            public void onViewDetachedFromWindow(View view) {
                controller.unregisterCallback(callback);
            }
        });
    }

    private static boolean isPlaying(@Nullable PlaybackState state) {
        return state != null && (state.getState() == PlaybackState.STATE_PLAYING
                || state.getState() == PlaybackState.STATE_BUFFERING);
    }

    // endregion

    // region Settings.

    private View createSettings() {
        LinearLayout list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(Dim.dp16, 0, Dim.dp16, Dim.dp16);

        addChoice(list, str("morphe_music_spectrogram_colors"), Settings.SPECTROGRAM_COLORS,
                List.of(SpectrogramColors.values()), colors -> str(switch (colors) {
                    case FIRE -> "morphe_music_spectrogram_colors_fire";
                    case GRAY -> "morphe_music_spectrogram_colors_gray";
                    case BLUE_YELLOW -> "morphe_music_spectrogram_colors_blue_yellow";
                }));
        addChoice(list, str("morphe_music_spectrogram_spacing"), Settings.SPECTROGRAM_LOGARITHMIC,
                List.of(true, false), isMusical -> str(isMusical
                        ? "morphe_music_spectrogram_spacing_musical"
                        : "morphe_music_spectrogram_spacing_even"));
        addChoice(list, str("morphe_music_spectrogram_quality"), Settings.SPECTROGRAM_QUALITY,
                List.of(SpectrogramQuality.values()), quality -> str(switch (quality) {
                    case LOW -> "morphe_music_spectrogram_quality_low";
                    case MEDIUM -> "morphe_music_spectrogram_quality_medium";
                    case HIGH -> "morphe_music_spectrogram_quality_high";
                    case MAXIMUM -> "morphe_music_spectrogram_quality_maximum";
                }));

        addSlider(list, QUIET_SOUNDS_MAX, QUIET_SOUNDS_HIDDEN_DB - Settings.SPECTROGRAM_FLOOR.get(),
                progress -> str("morphe_music_spectrogram_quiet", str(progress < QUIET_SOUNDS_NORMAL
                        ? "morphe_music_spectrogram_quiet_hidden"
                        : progress < QUIET_SOUNDS_BOOSTED
                        ? "morphe_music_spectrogram_quiet_normal"
                        : "morphe_music_spectrogram_quiet_boosted")),
                progress -> Settings.SPECTROGRAM_FLOOR.save(QUIET_SOUNDS_HIDDEN_DB - progress));

        IntFunction<Integer> toSyncMillis = progress -> MIN_SYNC_MILLIS + progress * SYNC_STEP_MILLIS;
        addSlider(list, (MAX_SYNC_MILLIS - MIN_SYNC_MILLIS) / SYNC_STEP_MILLIS,
                (Settings.SPECTROGRAM_SYNC.get() - MIN_SYNC_MILLIS) / SYNC_STEP_MILLIS,
                progress -> str("morphe_music_spectrogram_sync", toSyncMillis.apply(progress)),
                progress -> Settings.SPECTROGRAM_SYNC.save(toSyncMillis.apply(progress)));

        LinearLayout.LayoutParams resetParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Dim.dp36);
        resetParams.topMargin = Dim.dp16;
        list.addView(CustomDialog.createButton(context, str("morphe_settings_reset"), () -> {
            PAGE_SETTINGS.forEach(Setting::resetToDefault);
            picture.onSettingsChanged();
            settings.removeAllViews();
            settings.addView(createSettings());
        }), resetParams);
        return list;
    }

    private <T> void addChoice(LinearLayout list, String title, Setting<T> setting, List<T> options,
                               Function<T, String> label) {
        list.addView(CustomDialog.createSectionTitle(context, title));
        ChoiceGroup<T> choice = ChoiceGroup.chips(context, option -> {
            setting.save(option);
            picture.onSettingsChanged();
        });
        choice.setOptions(options, label);
        choice.setChecked(setting.get());
        list.addView(choice.getView());
    }

    private void addSlider(LinearLayout list, int max, int progress, IntFunction<String> title, IntConsumer save) {
        TextView titleView = CustomDialog.createSectionTitle(context, title.apply(Utils.clamp(progress, 0, max)));
        list.addView(titleView);

        SeekBar slider = SheetBottomDialog.createSlider(context);
        slider.setMax(max);
        slider.setProgress(progress);
        slider.setOnSeekBarChangeListener((SliderMoved) (bar, newProgress, fromUser) -> {
            if (!fromUser) return;
            titleView.setText(title.apply(newProgress));
            save.accept(newProgress);
            picture.onSettingsChanged();
        });
        list.addView(slider, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    // endregion
}
