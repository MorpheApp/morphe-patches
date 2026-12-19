/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6697
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.music.patches.SoundFxProfile.BAND_COUNT;
import static app.morphe.extension.music.patches.SoundFxProfile.MAX_BASS_DB;
import static app.morphe.extension.music.patches.SoundFxProfile.MAX_EQ_DB;
import static app.morphe.extension.music.patches.SoundFxProfile.MAX_PERCENT;
import static app.morphe.extension.music.patches.SoundFxProfile.MAX_SPEED;
import static app.morphe.extension.music.patches.SoundFxProfile.MAX_TURNS_PER_MINUTE;
import static app.morphe.extension.music.patches.SoundFxProfile.MIN_SPEED;
import static app.morphe.extension.music.patches.SoundFxProfile.MIN_TURNS_PER_MINUTE;
import static app.morphe.extension.music.patches.SoundFxProfile.PRESET_8D;
import static app.morphe.extension.music.patches.SoundFxProfile.PRESET_CUSTOM;
import static app.morphe.extension.music.patches.SoundFxProfile.PRESET_FLAT;
import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.ChoiceGroup;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;

/**
 * Sheet of the Sound Studio effects. Changes apply while they are made.
 */
public final class SoundFxDialog {

    private static final int ACCENT_ORANGE = Color.parseColor("#FF7A1A");
    /** Steps of the speed sliders, which change the speed by 0.01. */
    private static final float SPEED_STEP = 0.01f;
    /** Steps of the bass slider, which change the bass by 0.5 dB. */
    private static final float BASS_STEP_DB = 0.5f;
    /** Steps of the turns slider, which change the turns by 0.1. */
    private static final float TURNS_STEP = 0.1f;
    private static final long RADAR_FRAME_MILLIS = 33;
    private static final int EQ_BAR_HEIGHT_DP = 165;
    private static final int RADAR_SIZE_DP = 74;

    /** Resource keys of the names of {@link SoundFxProfile#PRESETS}, in the same order. */
    private static final String[] PRESET_NAME_KEYS = {
            "custom", "flat", "beat_blast", "panoramic_360", "hi_fi_live", "clear_vocal", "mega_bass",
            "bass_boost", "dj_club", "vinyl", "jazz", "pop", "rock", "crl",
            "slowed_reverb", "nightcore", "8d"
    };

    private final Context context;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SoundFxProfile profile = SoundFxEngine.getProfile();
    private final boolean speedAvailable = PlaybackSpeedPatch.isPatchIncluded()
            && Settings.PLAYBACK_SPEED_ENABLED.get();

    private final List<View> presetChips = new ArrayList<>();
    private final List<Runnable> refreshers = new ArrayList<>();
    private final EqBar[] eqBars = new EqBar[BAND_COUNT];
    private Switch effectsSwitch;
    private ChoiceGroup<Integer> eightDMode;
    private RadarView radar;
    /** Set while the views are updated from the profile, so their listeners change nothing. */
    private boolean syncing;

    private final Runnable radarTicker = new Runnable() {
        @Override
        public void run() {
            radar.setAngle(SoundFxEngine.getLiveEightDAngleRad(),
                    profile.enabled && profile.eightDEnabled,
                    profile.eightDMode == SoundFxProfile.EIGHT_D_MODE_EAR_TO_EAR);
            handler.postDelayed(this, RADAR_FRAME_MILLIS);
        }
    };

    public static void show(Context context) {
        try {
            new SoundFxDialog(context).open();
        } catch (Exception ex) {
            Logger.printException(() -> "Could not show Sound Studio", ex);
        }
    }

    private SoundFxDialog(Context context) {
        this.context = context;
    }

    // region Texts, also used by Ask Music.

    public static String presetName(String preset) {
        final int index = SoundFxProfile.PRESETS.indexOf(preset);
        return str(index < 0
                ? "morphe_music_sound_studio_preset_custom"
                : "morphe_music_sound_studio_preset_" + PRESET_NAME_KEYS[index]);
    }

    public static String percent(int value) {
        return str("morphe_music_sound_studio_percent", value);
    }

    public static String speedText(float speed) {
        return str("morphe_music_sound_studio_speed_value", String.format(Locale.US, "%.2f", speed));
    }

    public static String bassText(float db) {
        return str("morphe_music_smart_loudness_gain_value", String.format(Locale.US, "%.1f", db));
    }

    public static String eightDModeName(int mode) {
        return str(mode == SoundFxProfile.EIGHT_D_MODE_EAR_TO_EAR
                ? "morphe_music_sound_studio_8d_ear_to_ear"
                : "morphe_music_sound_studio_8d_round");
    }

    // endregion

    private void open() {
        LinearLayout sheet = SheetBottomDialog.createMainLayout(context, str("morphe_music_sound_studio_title"));
        LinearLayout body = vertical();
        SheetBottomDialog.addScrollableContent(sheet, body);

        effectsSwitch = CustomDialog.createSwitch(context, str("morphe_music_sound_studio_effects"), profile.enabled);
        stylePillSwitch(effectsSwitch);
        effectsSwitch.setOnCheckedChangeListener((view, checked) -> {
            if (syncing) return;
            profile.enabled = checked;
            applyChange();
        });
        body.addView(effectsSwitch);
        body.addView(CustomDialog.createSecondaryText(context, str("morphe_music_sound_studio_effects_summary"), 14));

        addPresets(body);
        addSpatial(body);
        addEqualizer(body);
        addTone(body);
        if (speedAvailable) addSpeed(body);
        addEightD(body);

        Button reset = CustomDialog.createButton(context, str("morphe_settings_reset"), () -> {
            profile.resetToFlat();
            profile.enabled = false;
            applyChange();
        });
        Button close = CustomDialog.createAccentButton(context, str("morphe_settings_close"), null);
        sheet.addView(CustomDialog.createButtonRow(context, reset, close));

        SheetBottomDialog.SlideDialog dialog = SheetBottomDialog.createSlideDialog(context, sheet);
        close.setOnClickListener(v -> dialog.dismiss());
        dialog.setOnDismissListener(d -> handler.removeCallbacks(radarTicker));

        refreshViews();
        dialog.show();
        handler.post(radarTicker);
    }

    // region Sections.

    private void addPresets(LinearLayout body) {
        body.addView(CustomDialog.createSectionTitle(context, str("morphe_music_sound_studio_presets")));

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (String preset : SoundFxProfile.PRESETS) {
            Button chip = CustomDialog.createButton(context, presetName(preset), () -> {
                if (PRESET_8D.equals(preset) && profile.enabled && profile.eightDEnabled) {
                    // The 8D chip turns 8D off again.
                    setEightD(false);
                } else {
                    profile.applyPreset(preset);
                }
                applyChange();
            });
            chip.setTag(preset);
            LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) chip.getLayoutParams();
            params.setMarginEnd(Dim.dp8);
            row.addView(chip, params);
            presetChips.add(chip);
        }
        HorizontalScrollView scroll = new HorizontalScrollView(context);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(row);
        body.addView(scroll);
        refreshers.add(this::refreshPresetChips);
    }

    private void addSpatial(LinearLayout body) {
        body.addView(CustomDialog.createSectionTitle(context, str("morphe_music_sound_studio_spatial")));
        LinearLayout card = card(body);
        addSwitch(card, "morphe_music_sound_studio_panoramic", () -> profile.panoramic360, checked -> {
            if (checked) setCustom();
            profile.panoramic360 = checked;
        });
        addSlider(card, "morphe_music_sound_studio_panoramic_width", MAX_PERCENT,
                () -> profile.panoramicWidthPct, SoundFxDialog::percent, value -> {
                    setCustom();
                    profile.panoramic360 = true;
                    profile.panoramicWidthPct = value;
                });
        addSlider(card, "morphe_music_sound_studio_mega_bass", MAX_PERCENT,
                () -> profile.megaBassPct, SoundFxDialog::percent, value -> {
                    setCustom();
                    profile.megaBassPct = value;
                });
        addSlider(card, "morphe_music_sound_studio_beat_blast", MAX_PERCENT,
                () -> profile.beatBlastPct, SoundFxDialog::percent, value -> {
                    setCustom();
                    profile.beatBlastPct = value;
                });
        addSlider(card, "morphe_music_sound_studio_vocal_clarity", MAX_PERCENT,
                () -> profile.vocalClarityPct, SoundFxDialog::percent, value -> {
                    setCustom();
                    profile.vocalClarityPct = value;
                });
    }

    private void addEqualizer(LinearLayout body) {
        body.addView(CustomDialog.createSectionTitle(context, str("morphe_music_sound_studio_equalizer")));
        LinearLayout card = card(body);
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < BAND_COUNT; i++) {
            final int band = i;
            eqBars[i] = new EqBar(context, SoundFxProfile.BAND_LABELS[i], db -> {
                setCustom();
                profile.eqDb[band] = db;
                applyChange();
            });
            row.addView(eqBars[i], new LinearLayout.LayoutParams(0, Dim.dp(EQ_BAR_HEIGHT_DP), 1));
        }
        card.addView(row);
        refreshers.add(() -> {
            for (int i = 0; i < BAND_COUNT; i++) eqBars[i].setDb(profile.eqDb[i]);
        });
    }

    private void addTone(LinearLayout body) {
        body.addView(CustomDialog.createSectionTitle(context, str("morphe_music_sound_studio_tone")));
        LinearLayout card = card(body);
        addSlider(card, "morphe_music_sound_studio_sub_bass", Math.round(MAX_BASS_DB / BASS_STEP_DB),
                () -> Math.round(profile.bassDb / BASS_STEP_DB),
                value -> bassText(value * BASS_STEP_DB),
                value -> {
                    setCustom();
                    profile.bassDb = value * BASS_STEP_DB;
                });
        addSlider(card, "morphe_music_sound_studio_reverb", MAX_PERCENT,
                () -> profile.reverbPct, SoundFxDialog::percent, value -> {
                    setCustom();
                    profile.reverbPct = value;
                });
        addSlider(card, "morphe_music_sound_studio_drive", MAX_PERCENT,
                () -> profile.drivePct, SoundFxDialog::percent, value -> {
                    setCustom();
                    profile.drivePct = value;
                });
    }

    private void addSpeed(LinearLayout body) {
        body.addView(CustomDialog.createSectionTitle(context, str("morphe_music_sound_studio_speed")));
        LinearLayout card = card(body);
        final int max = Math.round((MAX_SPEED - MIN_SPEED) / SPEED_STEP);
        final int normal = Math.round((1f - MIN_SPEED) / SPEED_STEP);
        // One slider changes the pitch with the speed, the other keeps it. The other slider shows 1x.
        for (boolean pitchFollows : new boolean[]{true, false}) {
            addSlider(card, pitchFollows
                            ? "morphe_music_sound_studio_speed_pitch"
                            : "morphe_music_sound_studio_tempo", max,
                    () -> profile.pitchFollows == pitchFollows
                            ? Math.round((profile.speed - MIN_SPEED) / SPEED_STEP)
                            : normal,
                    value -> speedText(MIN_SPEED + value * SPEED_STEP),
                    value -> {
                        setCustom();
                        profile.speed = MIN_SPEED + value * SPEED_STEP;
                        profile.pitchFollows = pitchFollows;
                    });
        }
    }

    private void addEightD(LinearLayout body) {
        body.addView(CustomDialog.createSectionTitle(context, str("morphe_music_sound_studio_8d")));
        LinearLayout card = card(body);
        addSwitch(card, "morphe_music_sound_studio_8d_enabled", () -> profile.eightDEnabled, this::setEightD);

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        radar = new RadarView(context);
        row.addView(radar, new LinearLayout.LayoutParams(Dim.dp(RADAR_SIZE_DP), Dim.dp(RADAR_SIZE_DP)));

        LinearLayout side = vertical();
        side.addView(CustomDialog.createSecondaryText(context, str("morphe_music_sound_studio_8d_summary"), 14));
        eightDMode = ChoiceGroup.chips(context, mode -> {
            if (syncing) return;
            profile.eightDMode = mode;
            applyChange();
        });
        eightDMode.setOptions(List.of(SoundFxProfile.EIGHT_D_MODE_ROUND, SoundFxProfile.EIGHT_D_MODE_EAR_TO_EAR),
                SoundFxDialog::eightDModeName);
        side.addView(eightDMode.getView());
        LinearLayout.LayoutParams sideParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        sideParams.setMarginStart(Dim.dp12);
        row.addView(side, sideParams);
        card.addView(row);
        refreshers.add(() -> eightDMode.setChecked(profile.eightDMode));

        addSlider(card, "morphe_music_sound_studio_8d_amount", MAX_PERCENT,
                () -> profile.eightDAmountPct, SoundFxDialog::percent, value -> profile.eightDAmountPct = value);
        final int minTurns = Math.round(MIN_TURNS_PER_MINUTE / TURNS_STEP);
        addSlider(card, "morphe_music_sound_studio_8d_turns",
                Math.round(MAX_TURNS_PER_MINUTE / TURNS_STEP) - minTurns,
                () -> Math.round(profile.eightDTurnsPerMin / TURNS_STEP) - minTurns,
                value -> String.format(Locale.US, "%.1f", (value + minTurns) * TURNS_STEP),
                value -> profile.eightDTurnsPerMin = (value + minTurns) * TURNS_STEP);
        addSlider(card, "morphe_music_sound_studio_8d_height", MAX_PERCENT,
                () -> profile.eightDHeightPct, SoundFxDialog::percent, value -> profile.eightDHeightPct = value);
        addSlider(card, "morphe_music_sound_studio_8d_room", MAX_PERCENT,
                () -> profile.roomPct, SoundFxDialog::percent, value -> profile.roomPct = value);
        addSwitch(card, "morphe_music_sound_studio_8d_bass_center", () -> profile.eightDBassCenter,
                checked -> profile.eightDBassCenter = checked);
        addSwitch(card, "morphe_music_sound_studio_8d_reverse", () -> profile.eightDReverse,
                checked -> profile.eightDReverse = checked);
    }

    // endregion

    // region Changes.

    /**
     * A change of a single effect turns the effects on and makes the preset custom.
     */
    private void setCustom() {
        profile.enabled = true;
        profile.preset = PRESET_CUSTOM;
    }

    private void setEightD(boolean enabled) {
        if (enabled) {
            profile.enabled = true;
        } else if (PRESET_8D.equals(profile.preset)) {
            profile.preset = PRESET_FLAT;
        }
        profile.eightDEnabled = enabled;
    }

    private void applyChange() {
        profile.sanitize();
        SoundFxEngine.applyAndSave(profile);
        refreshViews();
    }

    private void refreshViews() {
        syncing = true;
        try {
            effectsSwitch.setChecked(profile.enabled);
            for (Runnable refresher : refreshers) refresher.run();
        } finally {
            syncing = false;
        }
    }

    private void refreshPresetChips() {
        for (View chip : presetChips) {
            String preset = (String) chip.getTag();
            final boolean selected;
            if (PRESET_8D.equals(preset)) {
                selected = profile.enabled && profile.eightDEnabled;
            } else if (PRESET_FLAT.equals(preset)) {
                selected = profile.enabled && PRESET_FLAT.equals(profile.preset) && !profile.eightDEnabled;
            } else {
                selected = profile.enabled && preset.equals(profile.preset);
            }
            CustomDialog.setButtonColors((TextView) chip, selected);
        }
    }

    // endregion

    // region Views.

    private interface IntGetter {
        int get();
    }

    private interface BooleanGetter {
        boolean get();
    }

    private interface Formatter {
        String format(int value);
    }

    private LinearLayout vertical() {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout card(LinearLayout body) {
        LinearLayout card = vertical();
        card.setPadding(Dim.dp12, Dim.dp8, Dim.dp12, Dim.dp8);
        card.setBackground(CustomDialog.createCardBackground());
        body.addView(card);
        return card;
    }

    private static void stylePillSwitch(Switch sw) {
        sw.setTrackTintList(null);
        sw.setThumbTintList(null);
        sw.setShowText(false);
        sw.setSwitchMinWidth(Dim.dp(50));

        GradientDrawable onTrack = new GradientDrawable();
        onTrack.setColor(ACCENT_ORANGE);
        onTrack.setCornerRadius(Dim.dp(14));
        onTrack.setSize(Dim.dp(50), Dim.dp(28));

        GradientDrawable offTrack = new GradientDrawable();
        offTrack.setColor(ThemeUtils.getDialogFaintColor());
        offTrack.setCornerRadius(Dim.dp(14));
        offTrack.setSize(Dim.dp(50), Dim.dp(28));

        StateListDrawable track = new StateListDrawable();
        track.addState(new int[]{android.R.attr.state_checked}, onTrack);
        track.addState(new int[]{}, offTrack);
        sw.setTrackDrawable(track);

        GradientDrawable pillThumb = new GradientDrawable();
        pillThumb.setColor(Color.WHITE);
        pillThumb.setSize(Dim.dp(26), Dim.dp(22));
        pillThumb.setCornerRadius(Dim.dp(11));
        pillThumb.setStroke(Dim.dp(1), Color.parseColor("#22000000"));
        sw.setThumbDrawable(new InsetDrawable(pillThumb, Dim.dp(3), Dim.dp(3), Dim.dp(3), Dim.dp(3)));
    }

    private static void stylePillSlider(SeekBar slider) {
        slider.setProgressTintList(null);
        slider.setProgressBackgroundTintList(null);
        slider.setThumbTintList(null);
        slider.setSplitTrack(false);
        slider.setPadding(Dim.dp(14), Dim.dp(6), Dim.dp(14), Dim.dp(6));

        GradientDrawable thumb = new GradientDrawable();
        thumb.setColor(Color.WHITE);
        thumb.setSize(Dim.dp(28), Dim.dp(18));
        thumb.setCornerRadius(Dim.dp(9));
        thumb.setStroke(Dim.dp(1), Color.parseColor("#22000000"));
        slider.setThumb(thumb);
        slider.setThumbOffset(Dim.dp(14));

        GradientDrawable trackBg = new GradientDrawable();
        trackBg.setColor(ThemeUtils.getDialogFaintColor());
        trackBg.setCornerRadius(Dim.dp(3));

        GradientDrawable trackFill = new GradientDrawable();
        trackFill.setColor(ACCENT_ORANGE);
        trackFill.setCornerRadius(Dim.dp(3));

        ClipDrawable trackProg = new ClipDrawable(trackFill, Gravity.START, ClipDrawable.HORIZONTAL);
        LayerDrawable layers = new LayerDrawable(new Drawable[]{trackBg, trackProg});
        layers.setId(0, android.R.id.background);
        layers.setId(1, android.R.id.progress);
        layers.setLayerHeight(0, Dim.dp(5));
        layers.setLayerHeight(1, Dim.dp(5));
        layers.setLayerGravity(0, Gravity.CENTER_VERTICAL);
        layers.setLayerGravity(1, Gravity.CENTER_VERTICAL);
        slider.setProgressDrawable(layers);
    }

    /**
     * @param change Changes the profile, which is then applied.
     */
    private void addSwitch(LinearLayout parent, String titleKey, BooleanGetter value, Consumer<Boolean> change) {
        Switch view = CustomDialog.createSwitch(context, str(titleKey), value.get());
        stylePillSwitch(view);
        view.setTextSize(14);
        view.setOnCheckedChangeListener((CompoundButton button, boolean checked) -> {
            if (syncing) return;
            change.accept(checked);
            applyChange();
        });
        parent.addView(view);
        refreshers.add(() -> view.setChecked(value.get()));
    }

    /**
     * @param max    Highest value. The lowest is 0.
     * @param change Changes the profile, which is then applied.
     */
    private void addSlider(LinearLayout parent, String titleKey, int max, IntGetter value,
                           Formatter format, IntConsumer change) {
        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(LinearLayout.HORIZONTAL);
        labels.setPadding(0, Dim.dp8, 0, 0);
        labels.addView(CustomDialog.createText(context, str(titleKey), 14),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView valueView = CustomDialog.createSecondaryText(context, "", 14);
        labels.addView(valueView);
        parent.addView(labels);

        SeekBar slider = SheetBottomDialog.createSlider(context);
        stylePillSlider(slider);
        slider.setContentDescription(str(titleKey));
        slider.setMax(max);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                valueView.setText(format.format(progress));
                if (syncing || !fromUser) return;
                change.accept(progress);
                applyChange();
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
            }
        });
        parent.addView(slider, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        refreshers.add(() -> {
            final int progress = Math.max(0, Math.min(max, value.get()));
            slider.setProgress(progress);
            valueView.setText(format.format(progress));
        });
    }

    /**
     * Vertical slider of an equalizer band.
     */
    @SuppressLint("ViewConstructor")
    private static final class EqBar extends View {
        private static final float STEP_DB = 0.5f;

        private final String label;
        private final Consumer<Float> onChange;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int textColor = ThemeUtils.getDialogTextColor();
        private final int secondaryColor = ThemeUtils.getDialogSecondaryTextColor();
        private final int trackColor = ThemeUtils.getDialogFaintColor();
        private float db;

        EqBar(Context context, String label, Consumer<Float> onChange) {
            super(context);
            this.label = label;
            this.onChange = onChange;
            setContentDescription(label);
            paint.setTextAlign(Paint.Align.CENTER);
        }

        void setDb(float db) {
            this.db = db;
            invalidate();
        }

        private float trackTop() {
            return Dim.dp24;
        }

        private float trackBottom() {
            return getHeight() - Dim.dp(22);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final float cx = getWidth() / 2f;
            final float top = trackTop();
            final float bottom = trackBottom();
            final float middle = (top + bottom) / 2f;
            final float thumbY = top + (MAX_EQ_DB - db) / (2 * MAX_EQ_DB) * (bottom - top);
            final float halfWidth = Dim.dp1 * 1.5f;

            paint.setTextSize(Dim.dp(10));
            paint.setColor(Math.abs(db) >= STEP_DB ? textColor : secondaryColor);
            final int rounded = Math.round(db);
            canvas.drawText((rounded > 0 ? "+" : "") + rounded, cx, Dim.dp(13), paint);

            paint.setColor(trackColor);
            canvas.drawRoundRect(cx - halfWidth, top, cx + halfWidth, bottom, halfWidth, halfWidth, paint);
            paint.setColor(textColor);
            canvas.drawRoundRect(cx - halfWidth, Math.min(middle, thumbY), cx + halfWidth,
                    Math.max(middle, thumbY), halfWidth, halfWidth, paint);
            canvas.drawCircle(cx, thumbY, Dim.dp(6), paint);

            paint.setColor(secondaryColor);
            canvas.drawText(label, cx, getHeight() - Dim.dp(5), paint);
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    // Keeps the sheet from taking the drag.
                    getParent().requestDisallowInterceptTouchEvent(true);
                    // Fall through.
                case MotionEvent.ACTION_MOVE:
                    final float top = trackTop();
                    final float bottom = trackBottom();
                    final float y = Math.max(top, Math.min(bottom, event.getY()));
                    final float newDb = Math.round((MAX_EQ_DB - (y - top) / (bottom - top) * 2 * MAX_EQ_DB) / STEP_DB) * STEP_DB;
                    if (newDb != db) {
                        db = newDb;
                        invalidate();
                        onChange.accept(newDb);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    getParent().requestDisallowInterceptTouchEvent(false);
                    return true;
                default:
                    return false;
            }
        }
    }

    /**
     * Shows where the sound is while 8D turns it around the head.
     */
    private static final class RadarView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int textColor = ThemeUtils.getDialogTextColor();
        private final int faintColor = ThemeUtils.getDialogFaintColor();
        private double angle;
        private boolean active;
        private boolean earToEar;

        RadarView(Context context) {
            super(context);
        }

        void setAngle(double angle, boolean active, boolean earToEar) {
            if (!active && !this.active && earToEar == this.earToEar) return;
            this.angle = angle;
            this.active = active;
            this.earToEar = earToEar;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final float cx = getWidth() / 2f, cy = getHeight() / 2f;
            final float radius = Math.min(cx, cy) - Dim.dp2;

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Dim.dp1);
            paint.setColor(faintColor);
            canvas.drawCircle(cx, cy, radius, paint);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(cx, cy, radius * 0.25f, paint);

            final float orbit = radius * 0.72f;
            final float x = active ? cx + (float) Math.sin(angle) * orbit : cx - orbit;
            final float y = active && !earToEar ? cy - (float) Math.cos(angle) * orbit : cy;
            paint.setColor(active ? textColor : faintColor);
            canvas.drawCircle(x, y, Dim.dp(4), paint);
        }
    }

    // endregion
}
