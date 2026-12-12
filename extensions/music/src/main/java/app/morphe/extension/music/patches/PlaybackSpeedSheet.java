/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6278
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.shared.ui.Dim.dp;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.method.DigitsKeyListener;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.function.Consumer;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.SheetBottomDialog;

/** Shared player sheet for the overflow and native playback speed actions. */
final class PlaybackSpeedSheet {
    private static final BigDecimal STEP = new BigDecimal("0.01");

    @Nullable
    private static SheetBottomDialog.SlideDialog activeDialog;

    private final FactorPanel factors;
    private final EditText speedInput;
    private final EditText pitchInput;
    private final Switch link;
    private final SheetBottomDialog.SlideDialog dialog;
    private final ResetIcon resetIcon;
    private String independentPitch;
    @Nullable
    private ValueAnimator resetMotion;

    static void show(Activity activity) {
        if (activeDialog != null && activeDialog.isShowing()) return;
        PlaybackSpeedSheet sheet = new PlaybackSpeedSheet(activity);
        sheet.dialog.show();
        activeDialog = sheet.dialog;
    }

    private PlaybackSpeedSheet(Activity activity) {
        int textColor = ThemeUtils.getDialogTextColor();
        LinearLayout sheet = SheetBottomDialog.createMainLayout(activity, null);
        sheet.setPadding(dp(20), 0, dp(20), dp(16));
        sheet.setFocusableInTouchMode(true);
        sheet.addView(SheetBottomDialog.createTitle(activity,
                str("morphe_music_playback_speed_sheet_title"), ThemeUtils.getDialogTitleColor()));

        ScrollView scroll = SheetBottomDialog.createCappedScrollView(activity, 55);
        LinearLayout controls = new LinearLayout(activity);
        controls.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(controls);
        sheet.addView(scroll);

        factors = new FactorPanel(activity, textColor);
        controls.addView(factors);
        speedInput = factors.speed.input;
        pitchInput = factors.pitch.input;
        speedInput.setOnEditorActionListener((view, action, event) -> onEditorAction(action));
        pitchInput.setOnEditorActionListener((view, action, event) -> onEditorAction(action));
        independentPitch = pitchInput.getText().toString();

        link = new Switch(activity);
        link.setText(str("morphe_music_playback_speed_change_pitch_title"));
        link.setTextColor(textColor);
        link.setPaddingRelative(dp(4), 0, dp(4), 0);
        link.setMinHeight(dp(48));
        link.setChecked(Settings.PLAYBACK_SPEED_CHANGE_PITCH.get());
        controls.addView(link);
        updateLink(false);
        link.setOnCheckedChangeListener((button, linked) -> {
            if (linked) independentPitch = pitchInput.getText().toString();
            updateLink(true);
        });

        TextView defaultNote = new TextView(activity);
        defaultNote.setText(str("morphe_music_playback_factor_default"));
        defaultNote.setTextSize(13);
        defaultNote.setTextColor(textColor);
        defaultNote.setPaddingRelative(dp(4), dp(4), dp(4), dp(12));
        controls.addView(defaultNote);

        onTextChange(speedInput, text -> {
            if (link.isChecked()) pitchInput.setText(text);
        });

        LinearLayout actions = new LinearLayout(activity);
        actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        int resetText = ThemeUtils.getCancelOrNeutralButtonTextColor();
        Button resetButton = button(activity, str("morphe_settings_reset"), resetText,
                ThemeUtils.getCancelOrNeutralButtonBackgroundColor(), this::reset);
        resetIcon = new ResetIcon(resetText);
        resetIcon.setBounds(0, 0, dp(18), dp(18));
        resetButton.setCompoundDrawablesRelative(resetIcon, null, null, null);
        resetButton.setCompoundDrawablePadding(dp(6));
        LinearLayout.LayoutParams resetParams = new LinearLayout.LayoutParams(0, dp(48), 1);
        resetParams.setMarginEnd(dp(8));
        actions.addView(resetButton, resetParams);
        actions.addView(button(activity, str("morphe_music_playback_speed_apply"),
                ThemeUtils.getOkButtonTextColor(), ThemeUtils.getOkButtonBackgroundColor(), this::apply),
                new LinearLayout.LayoutParams(0, dp(48), 1));
        sheet.addView(actions);

        dialog = SheetBottomDialog.createSlideDialog(activity, sheet);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        }
        dialog.setOnDismissListener(closed -> {
            if (activeDialog == dialog) activeDialog = null;
            factors.stopMotion();
            if (resetMotion != null) resetMotion.cancel();
        });
        sheet.requestFocus();
    }

    private static Button button(Context context, String label, int textColor, int background, Runnable action) {
        Button button = new Button(context);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextColor(textColor);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setPaddingRelative(dp(8), 0, dp(8), 0);
        button.setStateListAnimator(null);
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(24));
        shape.setColor(background);
        int ripple = (textColor & 0x00FFFFFF) | 0x29000000;
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), shape, null));
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private boolean onEditorAction(int action) {
        if (action != EditorInfo.IME_ACTION_DONE) return false;
        apply();
        return true;
    }

    private static Button stepButton(Context context, String label, int textColor, Runnable action) {
        Button button = button(context, label, textColor, ThemeUtils.getDialogBackgroundColor(), action);
        button.setBackground(new InsetDrawable(button.getBackground(), dp(4)));
        button.setTextSize(22);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return button;
    }

    private static void onTextChange(EditText input, Consumer<CharSequence> changed) {
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                changed.accept(text);
            }
            @Override public void afterTextChanged(Editable text) {}
        });
    }

    private static String formatFactor(float factor) {
        return String.format(Locale.US, "%.2f", factor);
    }

    private void updateLink(boolean animate) {
        boolean linked = link.isChecked();
        pitchInput.setError(null);
        factors.pitch.setEditable(!linked);
        pitchInput.setText(linked ? speedInput.getText().toString() : independentPitch);
        factors.setLinked(linked, animate);
    }

    private void reset() {
        link.setChecked(false);
        speedInput.setError(null);
        speedInput.setText(formatFactor(PlaybackSpeedPatch.DEFAULT_FACTOR));
        pitchInput.setError(null);
        pitchInput.setText(formatFactor(PlaybackSpeedPatch.DEFAULT_FACTOR));
        if (resetMotion != null) resetMotion.cancel();
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        resetMotion = PlaybackSpeedGlyphs.timeline(460);
        resetMotion.addUpdateListener(frame -> {
            resetIcon.rotation = 360f * PlaybackSpeedGlyphs.ease(frame.getAnimatedFraction());
            resetIcon.invalidateSelf();
        });
        resetMotion.start();
    }

    @Nullable
    private static Float readFactor(EditText input) {
        Float factor = PlaybackSpeedPatch.parseFactor(input.getText().toString());
        if (factor == null) {
            input.setError(str("morphe_music_playback_factor_error"));
            input.requestFocus();
        }
        return factor;
    }

    private void apply() {
        Float speed = readFactor(speedInput);
        if (speed == null) return;

        boolean linked = link.isChecked();
        Float pitch;
        if (linked) {
            // Keep the pitch to use when the speed and pitch are not linked anymore.
            pitch = PlaybackSpeedPatch.parseFactor(independentPitch);
            if (pitch == null) pitch = Settings.PLAYBACK_PITCH.get();
        } else {
            pitch = readFactor(pitchInput);
            if (pitch == null) return;
        }

        PlaybackSpeedPatch.saveSettings(speed, pitch, linked);
        dialog.dismissImmediately();
    }

    private static final class FactorRow extends LinearLayout {
        final EditText input;
        final FactorIcon icon;
        final Button down;
        final Button up;

        FactorRow(Context context, boolean speed, float value, int textColor) {
            super(context);
            setGravity(Gravity.CENTER_VERTICAL);
            setPaddingRelative(dp(6), dp(8), dp(8), dp(8));
            GradientDrawable surface = new GradientDrawable();
            surface.setCornerRadius(dp(18));
            surface.setColor(ThemeUtils.getCancelOrNeutralButtonBackgroundColor());
            setBackground(surface);

            icon = new FactorIcon(context, speed, value, textColor);
            addView(icon, new LayoutParams(dp(42), dp(44)));
            LinearLayout field = new LinearLayout(context);
            field.setOrientation(VERTICAL);
            addView(field, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));

            String title = str(speed ? "morphe_music_playback_speed_factor_title"
                    : "morphe_music_playback_pitch_factor_title");
            TextView label = new TextView(context);
            label.setText(title);
            label.setTextSize(14);
            label.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            label.setTextColor(textColor);
            label.setPaddingRelative(dp(6), 0, 0, 0);

            input = new EditText(context);
            input.setId(View.generateViewId());
            input.setSingleLine(true);
            input.setKeyListener(DigitsKeyListener.getInstance("0123456789.,xX×"));
            input.setRawInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
            input.setTextColor(textColor);
            input.setText(formatFactor(value));
            input.setTextSize(17);
            input.setGravity(Gravity.CENTER);
            input.setSelectAllOnFocus(true);
            input.setImeOptions(EditorInfo.IME_ACTION_DONE);
            label.setLabelFor(input.getId());
            field.addView(label);

            LinearLayout values = new LinearLayout(context);
            values.setGravity(Gravity.CENTER_VERTICAL);
            field.addView(values);
            down = stepButton(context, "−", textColor, () -> step(false));
            up = stepButton(context, "+", textColor, () -> step(true));
            down.setContentDescription(str("morphe_music_playback_step_down", title));
            up.setContentDescription(str("morphe_music_playback_step_up", title));
            values.addView(down, new LayoutParams(dp(48), dp(48)));
            values.addView(input, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
            values.addView(up, new LayoutParams(dp(48), dp(48)));
            onTextChange(input, text -> {
                // Keep the last valid preview while a partial value is typed.
                Float factor = PlaybackSpeedPatch.parseFactor(text.toString());
                if (factor != null) icon.update(factor);
            });
        }

        void setEditable(boolean enabled) {
            input.setEnabled(enabled);
            down.setEnabled(enabled);
            up.setEnabled(enabled);
            down.setAlpha(enabled ? 1f : .4f);
            up.setAlpha(enabled ? 1f : .4f);
        }

        private void step(boolean increase) {
            Float current = readFactor(input);
            if (current == null) return;
            BigDecimal value = new BigDecimal(Float.toString(current))
                    .add(increase ? STEP : STEP.negate())
                    .max(new BigDecimal(Float.toString(PlaybackSpeedPatch.MIN_FACTOR)))
                    .min(new BigDecimal(Float.toString(PlaybackSpeedPatch.MAX_FACTOR)));
            input.setError(null);
            input.setText(value.toPlainString());
            input.setSelection(input.length());
        }
    }

    private static final class FactorIcon extends View {
        final boolean speed;
        final int color;
        final PlaybackSpeedGlyphs glyphs = new PlaybackSpeedGlyphs();
        float factor;
        float target;
        float accent;
        @Nullable ValueAnimator motion;

        FactorIcon(Context context, boolean speed, float value, int color) {
            super(context);
            this.speed = speed;
            this.color = color;
            factor = target = value;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void update(float value) {
            if (target == value) return;
            if (motion != null) motion.cancel();
            target = value;
            float start = factor;
            if (!ValueAnimator.areAnimatorsEnabled()) {
                factor = value;
                accent = 0f;
                invalidate();
                return;
            }
            motion = PlaybackSpeedGlyphs.timeline(420);
            float direction = value > start ? 1f : -1f;
            motion.addUpdateListener(frame -> {
                float progress = frame.getAnimatedFraction();
                factor = PlaybackSpeedGlyphs.lerp(start, value, PlaybackSpeedGlyphs.ease(progress));
                accent = direction * (float) Math.sin(progress * Math.PI);
                invalidate();
            });
            motion.start();
        }

        @Override protected void onDraw(Canvas canvas) {
            glyphs.factor(canvas, getWidth() * .5f, getHeight() * .5f, dp(15), speed,
                    factor, accent, color, 255);
        }
    }

    private static final class FactorPanel extends LinearLayout {
        final FactorRow speed;
        final FactorRow pitch;
        final PlaybackSpeedGlyphs glyphs = new PlaybackSpeedGlyphs();
        final Rect speedBounds = new Rect();
        final Rect pitchBounds = new Rect();
        final int color;
        float closure;
        float flash;
        @Nullable ValueAnimator motion;

        FactorPanel(Context context, int color) {
            super(context);
            this.color = color;
            setOrientation(VERTICAL);
            speed = new FactorRow(context, true, Settings.PLAYBACK_SPEED.get(), color);
            pitch = new FactorRow(context, false, Settings.PLAYBACK_PITCH.get(), color);
            addView(speed);
            LayoutParams pitchParams = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            pitchParams.setMargins(0, dp(8), 0, 0);
            addView(pitch, pitchParams);
        }

        void setLinked(boolean linked, boolean animate) {
            if (motion != null) motion.cancel();
            float end = linked ? 1f : 0f;
            if (!animate || !ValueAnimator.areAnimatorsEnabled()) {
                closure = end;
                flash = 0f;
                invalidate();
                return;
            }
            float start = closure;
            motion = PlaybackSpeedGlyphs.timeline(580);
            motion.addUpdateListener(frame -> {
                float progress = frame.getAnimatedFraction();
                closure = PlaybackSpeedGlyphs.lerp(start, end, PlaybackSpeedGlyphs.ease(progress));
                flash = linked ? Math.max(0f, 1f - Math.abs(progress - .73f) * 4f) : 0f;
                invalidate();
            });
            motion.start();
        }

        void stopMotion() {
            if (motion != null) motion.cancel();
            if (speed.icon.motion != null) speed.icon.motion.cancel();
            if (pitch.icon.motion != null) pitch.icon.motion.cancel();
        }

        @Override protected void dispatchDraw(Canvas canvas) {
            super.dispatchDraw(canvas);
            if (closure <= 0f) return;
            speed.icon.getDrawingRect(speedBounds);
            pitch.icon.getDrawingRect(pitchBounds);
            offsetDescendantRectToMyCoords(speed.icon, speedBounds);
            offsetDescendantRectToMyCoords(pitch.icon, pitchBounds);
            int alpha = Math.round(closure * 205f);
            glyphs.cuffs(canvas, speedBounds.exactCenterX(), speedBounds.exactCenterY(),
                    pitchBounds.exactCenterX(), pitchBounds.exactCenterY(), dp(18), closure, color, alpha);
            glyphs.sparkle(canvas, speedBounds.exactCenterX() + dp(14), speedBounds.exactCenterY() - dp(14),
                    dp(7), color, Math.round(flash * 220f));
        }
    }

    private static final class ResetIcon extends Drawable {
        final PlaybackSpeedGlyphs glyphs = new PlaybackSpeedGlyphs();
        final int color;
        float rotation;

        ResetIcon(int color) {
            this.color = color;
        }

        @Override public void draw(Canvas canvas) {
            glyphs.reset(canvas, getBounds().exactCenterX(), getBounds().exactCenterY(),
                    getBounds().width() * .35f, rotation, color);
        }
        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(@Nullable ColorFilter colorFilter) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
