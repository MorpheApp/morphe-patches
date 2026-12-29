/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7303
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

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

import app.morphe.extension.shared.settings.preference.ResettableEditTextPreference;
import app.morphe.extension.shared.ui.Dim;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
import static app.morphe.extension.youtube.patches.MiniplayerFooterWidth.MAX_DP;
import static app.morphe.extension.youtube.patches.MiniplayerFooterWidth.MIN_DP;

/** Inline width control inspired by anddea's SliderPreference. The row retains Morphe's input dialog. */
@SuppressWarnings({"unused", "deprecation"})
public final class MiniplayerFooterWidthPreference extends ResettableEditTextPreference {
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
        // Binding an existing preference must never rewrite it just because the UI range changed.
        var setting = getSetting();
        if (setting != null && !String.valueOf(setting.get()).equals(text)) {
            text = Integer.toString(MiniplayerFooterWidth.sliderWidth(text));
        }
        super.setText(text);
        notifyChanged();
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
            controls.addView(slider, MATCH_PARENT, Dim.dp(48));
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
            int width = MiniplayerFooterWidth.sliderWidth(getText());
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
                ticks.setStrokeWidth(Dim.dp(1));
                ticks.setColor(value.getCurrentTextColor());
            }

            @Override
            protected synchronized void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                if (!precise) return;
                int step = Dim.dp(24);
                for (int i = -getWidth() / step; i <= getWidth() / step; i++) {
                    float x = getWidth() / 2f + i * step;
                    canvas.drawLine(x, 0, x, Dim.dp(i % 5 == 0 ? 12 : 6), ticks);
                }
            }

            @Override
            @SuppressLint("ClickableViewAccessibility")
            public boolean onTouchEvent(MotionEvent event) {
                if (!isEnabled()) {
                    endTouch();
                    return false;
                }
                int action = event.getActionMasked();
                if (!touching && action != MotionEvent.ACTION_DOWN) return false;
                lastX = event.getX();
                if (action == MotionEvent.ACTION_DOWN) touching = true;
                // A slow drag should stay in normal mode until the finger pauses.
                if (action == MotionEvent.ACTION_DOWN || (!precise && action == MotionEvent.ACTION_MOVE
                        && Math.abs(lastX - holdX) > Dim.dp8)) {
                    holdX = lastX;
                    removeCallbacks(fineTune);
                    postDelayed(fineTune, 1000);
                }
                if (precise && action == MotionEvent.ACTION_MOVE) {
                    float delta = (lastX - anchorX) / Dim.dp(24);
                    setProgress(anchor + Math.round(getLayoutDirection() == LAYOUT_DIRECTION_RTL ? -delta : delta));
                    return true;
                }
                boolean finish = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL;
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
