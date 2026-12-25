/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7062
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.function.IntConsumer;
import java.util.function.IntFunction;

/**
 * Full screen page: title bar, spectrogram, and either the playback buttons or the settings below.
 * It slides up when opened and down when closed.
 */
final class SpectrogramScreen {
    private static final int[] SIZES = {1024, 2048, 4096, 8192};
    private final Context activity;
    private final SpectrogramOptions settings;
    private FrameLayout panel;
    private boolean showingSettings, closing;

    private SpectrogramScreen(Context activity) {
        this.activity = activity;
        settings = new SpectrogramOptions();
    }

    static void open(Context activity) {
        new SpectrogramScreen(activity).show();
    }

    private void show() {
        LinearLayout root = column();
        root.setBackgroundColor(Color.BLACK);
        root.setFitsSystemWindows(true);
        root.setVisibility(View.INVISIBLE);

        // Both the close button and the back gesture end up in dismiss, which slides out first.
        Dialog dialog = new Dialog(activity, android.R.style.Theme_DeviceDefault_NoActionBar) {
            @Override
            public void dismiss() {
                if (closing) return;
                closing = true;
                root.animate().translationY(root.getHeight()).setDuration(220)
                        .setInterpolator(new AccelerateInterpolator(1.5f))
                        .withEndAction(() -> {
                            SpectrogramAnalyzer.stop();
                            settings.save();
                            super.dismiss();
                        });
            }

            @Override
            public void cancel() {
                dismiss();
            }

            @Override
            @SuppressWarnings("deprecation")
            public void onBackPressed() {
                dismiss();
            }
        };

        LinearLayout bar = row();
        bar.setPadding(dp(8), dp(4), dp(8), dp(4));
        bar.addView(icon(SpectrogramIcon.DOWN, str("morphe_music_spectrogram_close"), v -> dialog.dismiss()), new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView heading = new TextView(activity);
        heading.setText(str("morphe_music_spectrogram_title"));
        heading.setTextColor(Color.WHITE);
        heading.setTextSize(17);
        heading.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        heading.setGravity(Gravity.CENTER);
        bar.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        bar.addView(icon(SpectrogramIcon.SLIDERS, str("morphe_music_spectrogram_settings"), v -> toggleSettings()),
                new LinearLayout.LayoutParams(dp(48), dp(48)));
        root.addView(bar);

        LinearLayout.LayoutParams picture = new LinearLayout.LayoutParams(-1, 0, 1);
        picture.setMargins(dp(12), 0, dp(12), dp(8));
        root.addView(new SpectrogramView(activity, settings), picture);

        panel = new FrameLayout(activity);
        panel.addView(controls());
        root.addView(panel, new LinearLayout.LayoutParams(-1, dp(104)));

        dialog.setContentView(root);
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setWindowAnimations(0);
        window.setDimAmount(0);
        SpectrogramAnalyzer.enabled = true;
        dialog.show();
        window.setLayout(-1, -1);
        root.post(() -> {
            root.setTranslationY(root.getHeight());
            root.setVisibility(View.VISIBLE);
            root.animate().translationY(0).setDuration(300).setInterpolator(new DecelerateInterpolator(2));
        });
    }

    /** Grows or shrinks the lower panel while the new content fades and rises into it. */
    private void toggleSettings() {
        showingSettings = !showingSettings;
        int target = showingSettings
                ? (int) (activity.getResources().getDisplayMetrics().heightPixels * 0.42f) : dp(104);
        ValueAnimator height = ValueAnimator.ofInt(panel.getHeight(), target);
        height.addUpdateListener(a -> {
            ViewGroup.LayoutParams params = panel.getLayoutParams();
            params.height = (int) a.getAnimatedValue();
            panel.setLayoutParams(params);
        });
        height.setDuration(280);
        height.setInterpolator(new DecelerateInterpolator(2));
        height.start();

        View next = showingSettings ? settingsList() : controls();
        panel.removeAllViews();
        panel.addView(next);
        next.setAlpha(0);
        next.setTranslationY(dp(24));
        next.animate().alpha(1).translationY(0).setDuration(280).setInterpolator(new DecelerateInterpolator(2));
    }

    private View controls() {
        AudioManager audio = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
        LinearLayout media = row();
        media.setGravity(Gravity.CENTER);
        media.addView(icon(SpectrogramIcon.PREVIOUS, str("morphe_music_spectrogram_previous"), v -> key(KeyEvent.KEYCODE_MEDIA_PREVIOUS)),
                new LinearLayout.LayoutParams(dp(64), dp(64)));

        SpectrogramIcon state = new SpectrogramIcon(audio.isMusicActive() ? SpectrogramIcon.PAUSE : SpectrogramIcon.PLAY, Color.BLACK);
        ImageView play = icon(SpectrogramIcon.PLAY, str("morphe_music_spectrogram_play_pause"), v -> key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
        play.setImageDrawable(state);
        play.setPadding(dp(18), dp(18), dp(18), dp(18));
        play.setBackground(rounded(Color.WHITE, 34));
        LinearLayout.LayoutParams middle = new LinearLayout.LayoutParams(dp(68), dp(68));
        middle.setMargins(dp(32), 0, dp(32), 0);
        media.addView(play, middle);
        // Playback can also change from a headset or the end of a song.
        play.post(new Runnable() {
            @Override
            public void run() {
                if (!play.isAttachedToWindow()) return;
                state.type = audio.isMusicActive() ? SpectrogramIcon.PAUSE : SpectrogramIcon.PLAY;
                state.invalidateSelf();
                play.postDelayed(this, 200);
            }
        });

        media.addView(icon(SpectrogramIcon.NEXT, str("morphe_music_spectrogram_next"), v -> key(KeyEvent.KEYCODE_MEDIA_NEXT)),
                new LinearLayout.LayoutParams(dp(64), dp(64)));
        media.setLayoutParams(new FrameLayout.LayoutParams(-1, dp(104)));
        return media;
    }

    private View settingsList() {
        LinearLayout list = column();
        list.setPadding(dp(16), 0, dp(16), dp(16));
        choice(list, str("morphe_music_spectrogram_colors"), new String[]{str("morphe_music_spectrogram_colors_fire"),
                str("morphe_music_spectrogram_colors_gray"), str("morphe_music_spectrogram_colors_blue_yellow")}, settings.palette,
                i -> settings.palette = i);
        choice(list, str("morphe_music_spectrogram_spacing"), new String[]{str("morphe_music_spectrogram_spacing_musical"),
                str("morphe_music_spectrogram_spacing_even")}, settings.log ? 0 : 1,
                i -> settings.log = i == 0);
        String[] quality = {str("morphe_music_spectrogram_quality_low"),
                str("morphe_music_spectrogram_quality_medium"), str("morphe_music_spectrogram_quality_high"),
                str("morphe_music_spectrogram_quality_maximum")};
        int size = 2;
        for (int i = 0; i < SIZES.length; i++) if (SIZES[i] == settings.size) size = i;
        slider(list, p -> str("morphe_music_spectrogram_quality", quality[p]), 3, size, p -> settings.setSize(SIZES[p]));
        slider(list, p -> str("morphe_music_spectrogram_quiet", str(p < 20
                ? "morphe_music_spectrogram_quiet_hidden"
                : p < 45 ? "morphe_music_spectrogram_quiet_normal" : "morphe_music_spectrogram_quiet_boosted")), 60,
                -settings.floor - 50, p -> settings.floor = -50 - p);
        // Further ahead than -250 ms there is often no audio to draw yet.
        slider(list, p -> str("morphe_music_spectrogram_sync", (p - 5) * 50), 15, settings.delay / 50 + 5,
                p -> settings.delay = (p - 5) * 50);

        LinearLayout reset = row();
        addChip(reset, chip(str("morphe_music_spectrogram_reset"), false, v -> {
            settings.reset();
            refreshSettings();
        }));
        list.addView(reset);

        ScrollView scroll = new ScrollView(activity);
        scroll.addView(list);
        return scroll;
    }

    /** Redraws the settings without animating and keeps the scroll position. */
    private void refreshSettings() {
        ScrollView old = (ScrollView) panel.getChildAt(0);
        int y = old.getScrollY();
        View next = settingsList();
        panel.removeAllViews();
        panel.addView(next);
        next.post(() -> next.scrollTo(0, y));
    }

    private void choice(LinearLayout list, String label, String[] names, int selected, IntConsumer onPick) {
        title(list, label);
        LinearLayout row = row();
        for (int i = 0; i < names.length; i++) {
            int which = i;
            addChip(row, chip(names[i], i == selected, v -> {
                onPick.accept(which);
                settings.save();
                refreshSettings();
            }));
        }
        list.addView(row);
    }

    private void slider(LinearLayout list, IntFunction<String> label, int max, int value, IntConsumer onChange) {
        TextView title = title(list, label.apply(value));
        SeekBar bar = new SeekBar(activity);
        bar.setMax(max);
        bar.setProgress(value);
        bar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));
        bar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(0xFF666666));
        bar.setPadding(dp(8), dp(8), dp(8), dp(8));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                if (!fromUser) return;
                onChange.accept(progress);
                title.setText(label.apply(progress));
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
                settings.save();
            }
        });
        list.addView(bar);
    }

    private void key(int code) {
        AudioManager audio = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
        audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
    }

    private TextView title(LinearLayout list, String value) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextColor(0xFFAAAAAA);
        view.setPadding(dp(4), dp(14), dp(4), dp(4));
        list.addView(view);
        return view;
    }

    private TextView chip(String label, boolean selected, View.OnClickListener listener) {
        TextView chip = new TextView(activity);
        chip.setText(label);
        chip.setTextSize(14);
        chip.setGravity(Gravity.CENTER);
        chip.setTextColor(selected ? Color.BLACK : Color.WHITE);
        chip.setBackground(rounded(selected ? Color.WHITE : 0xFF212121, 20));
        chip.setOnClickListener(listener);
        pressable(chip);
        return chip;
    }

    private void addChip(LinearLayout row, View chip) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(40), 1);
        params.setMargins(dp(4), dp(4), dp(4), dp(4));
        row.addView(chip, params);
    }

    private ImageView icon(int type, String description, View.OnClickListener listener) {
        ImageView view = new ImageView(activity);
        view.setImageDrawable(new SpectrogramIcon(type, Color.WHITE));
        view.setPadding(dp(12), dp(12), dp(12), dp(12));
        view.setContentDescription(description);
        view.setOnClickListener(listener);
        pressable(view);
        return view;
    }

    /** Shrinks a little while held down. */
    @SuppressLint("ClickableViewAccessibility")
    private static void pressable(View view) {
        view.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) v.animate().scaleX(0.9f).scaleY(0.9f).setDuration(80);
            else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                v.animate().scaleX(1).scaleY(1).setDuration(150);
            }
            return false;
        });
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private int dp(int value) {
        return (int) (value * activity.getResources().getDisplayMetrics().density);
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(activity);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }
}
