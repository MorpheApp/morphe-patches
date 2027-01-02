/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7303
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
import static app.morphe.extension.youtube.patches.MiniplayerFooterWidth.MAX_DP;
import static app.morphe.extension.youtube.patches.MiniplayerFooterWidth.MIN_DP;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.preference.ResettableEditTextPreference;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Width of the miniplayer with a footer, set with a slider in the row itself. Holding the slider still
 * changes to small steps, and a tap on the row or on the value opens the dialog to enter an exact width.
 */
@SuppressWarnings({"unused", "deprecation"})
public final class MiniplayerFooterWidthPreference extends ResettableEditTextPreference {

    private static final long FINE_TUNE_HOLD_MILLISECONDS = 1000;
    /**
     * How far the finger moves for one dp while fine-tuning, which is also the distance between the drawn ticks.
     */
    private static final int FINE_TUNE_STEP = Dim.dp24;
    private static final int TICKS_PER_LONG_TICK = 5;

    public MiniplayerFooterWidthPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected View onCreateView(ViewGroup parent) {
        return new WidthRow(getContext(), super.onCreateView(parent));
    }

    @Override
    protected void onBindView(View view) {
        super.onBindView(view);
        if (view instanceof WidthRow row) row.bind();
    }

    @Override
    public void setText(String text) {
        Setting<?> setting = getSetting();
        // Only a new width is fit into the range, so showing a saved width does not change it.
        if (setting != null && !setting.get().toString().equals(text)) {
            text = Integer.toString(widthOf(text));
        }
        super.setText(text);
        notifyChanged();
    }

    /**
     * @return The width in the range of the slider, or the default if the text is not a number.
     */
    private static int widthOf(@Nullable String text) {
        try {
            return Utils.clamp(Integer.parseInt(text), MIN_DP, MAX_DP);
        } catch (NumberFormatException ex) {
            Logger.printInfo(() -> "Invalid miniplayer width: " + text, ex);
            return Settings.MINIPLAYER_FOOTER_WIDTH.defaultValue;
        }
    }

    private void saveWidth(int width) {
        String value = Integer.toString(width);
        if (!value.equals(getText()) && callChangeListener(value)) setText(value);
    }

    private final class WidthRow extends LinearLayout {
        private final WidthSlider slider;
        private final TextView value;
        private final LinearLayout limits;

        WidthRow(Context context, View header) {
            super(context);
            setOrientation(VERTICAL);
            header.setOnClickListener(v -> showDialog(null));
            addView(header, MATCH_PARENT, WRAP_CONTENT);

            LinearLayout controls = new LinearLayout(context);
            controls.setOrientation(VERTICAL);
            controls.setPadding(Dim.dp16, 0, Dim.dp16, Dim.dp8);
            addView(controls, MATCH_PARENT, WRAP_CONTENT);

            limits = new LinearLayout(context);
            limits.addView(label(11, Gravity.START, MIN_DP), new LayoutParams(0, WRAP_CONTENT, 1));
            limits.addView(label(11, Gravity.END, MAX_DP), new LayoutParams(0, WRAP_CONTENT, 1));
            controls.addView(limits, MATCH_PARENT, WRAP_CONTENT);

            value = label(12, Gravity.CENTER, MIN_DP);
            slider = new WidthSlider(context);
            slider.setContentDescription(getTitle());
            slider.setMax(MAX_DP);
            slider.setMin(MIN_DP);
            slider.setKeyProgressIncrement(1);
            controls.addView(slider, MATCH_PARENT, Dim.dp48);
            value.setOnClickListener(v -> showDialog(null));
            controls.addView(value, MATCH_PARENT, WRAP_CONTENT);

            slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                    value.setText(progress + " dp");
                    if (fromUser && !slider.touching) saveWidth(progress);
                }

                @Override
                public void onStartTrackingTouch(SeekBar bar) {}

                @Override
                public void onStopTrackingTouch(SeekBar bar) {}
            });
        }

        private TextView label(int size, int gravity, int width) {
            TextView label = new TextView(getContext());
            label.setTextSize(size);
            label.setGravity(gravity);
            label.setText(width + " dp");
            return label;
        }

        void bind() {
            if (slider.touching && slider.isEnabled()) return;
            if (slider.touching) slider.endTouch();
            final int width = widthOf(getText());
            slider.setProgress(width);
            value.setText(width + " dp");
        }

        @SuppressLint("AppCompatCustomView")
        private final class WidthSlider extends SeekBar {
            private final Paint ticks = new Paint(Paint.ANTI_ALIAS_FLAG);
            private boolean touching;
            private boolean precise;
            private float lastX;
            private float holdX;
            private int anchor;
            private float anchorX;
            private final Runnable fineTune = () -> {
                if (!touching || !isEnabled()) return;
                precise = true;
                anchor = getProgress();
                anchorX = lastX;
                getParent().requestDisallowInterceptTouchEvent(true);
                limits.setAlpha(0);
                invalidate();
            };

            WidthSlider(Context context) {
                super(context);
                ticks.setStrokeWidth(Dim.dp1);
                ticks.setColor(value.getCurrentTextColor());
            }

            @Override
            protected synchronized void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                if (!precise) return;
                final int count = getWidth() / 2 / FINE_TUNE_STEP;
                for (int i = -count; i <= count; i++) {
                    final float x = getWidth() / 2f + i * FINE_TUNE_STEP;
                    canvas.drawLine(x, 0, x, i % TICKS_PER_LONG_TICK == 0 ? Dim.dp12 : Dim.dp6, ticks);
                }
            }

            @Override
            @SuppressLint("ClickableViewAccessibility")
            public boolean onTouchEvent(MotionEvent event) {
                if (!isEnabled()) {
                    endTouch();
                    return false;
                }
                final int action = event.getActionMasked();
                if (!touching && action != MotionEvent.ACTION_DOWN) return false;
                lastX = event.getX();
                if (action == MotionEvent.ACTION_DOWN) touching = true;
                // A slow drag should stay in normal mode until the finger pauses.
                if (action == MotionEvent.ACTION_DOWN || (!precise && action == MotionEvent.ACTION_MOVE
                        && Math.abs(lastX - holdX) > Dim.dp8)) {
                    holdX = lastX;
                    removeCallbacks(fineTune);
                    postDelayed(fineTune, FINE_TUNE_HOLD_MILLISECONDS);
                }
                if (precise && action == MotionEvent.ACTION_MOVE) {
                    final float delta = (lastX - anchorX) / FINE_TUNE_STEP;
                    setProgress(anchor + Math.round(getLayoutDirection() == LAYOUT_DIRECTION_RTL ? -delta : delta));
                    return true;
                }
                final boolean finish = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL;
                // End native tracking without jumping back to the absolute touch position.
                if (precise && finish) {
                    MotionEvent cancel = MotionEvent.obtain(event);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    super.onTouchEvent(cancel);
                    cancel.recycle();
                } else {
                    super.onTouchEvent(event);
                }
                if (finish) {
                    endTouch();
                    // Saving once avoids a restart prompt for every dp along the drag.
                    if (action == MotionEvent.ACTION_UP) saveWidth(getProgress());
                    else bind();
                }
                return true;
            }

            private void endTouch() {
                removeCallbacks(fineTune);
                touching = precise = false;
                limits.setAlpha(1);
                invalidate();
            }

            @Override
            protected void onDetachedFromWindow() {
                endTouch();
                super.onDetachedFromWindow();
            }
        }
    }
}
