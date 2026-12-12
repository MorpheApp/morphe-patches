/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6332
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.preference.Preference;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.music.patches.NavigationBarPatch;
import app.morphe.extension.music.patches.NavigationBarPatch.NavButtonInfo;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;

@SuppressWarnings({"deprecation", "unused"})
public class NavigationButtonsOrderPreference extends Preference {

    public NavigationButtonsOrderPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        updateSummary();
    }

    public NavigationButtonsOrderPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        updateSummary();
    }

    public NavigationButtonsOrderPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        updateSummary();
    }

    public NavigationButtonsOrderPreference(Context context) {
        super(context);
        updateSummary();
    }

    private void updateSummary() {
        if (Settings.NAVIGATION_BUTTONS_ORDER.isSetToDefault()) {
            setSummary(str("morphe_music_navigation_buttons_order_summary"));
            return;
        }

        List<NavButtonInfo> items = NavigationBarPatch.getOrderedNavigationButtons();
        List<String> labels = new ArrayList<>(items.size());
        for (NavButtonInfo item : items) {
            labels.add(item.label());
        }
        setSummary(String.join(" → ", labels));
    }

    @Override
    protected void onClick() {
        Context context = getContext();
        List<NavButtonInfo> buttons = NavigationBarPatch.getOrderedNavigationButtons();
        List<String> initialIds = new ArrayList<>(buttons.size());
        for (NavButtonInfo info : buttons) {
            initialIds.add(info.id());
        }

        int textColor = ThemeUtils.getDialogTextColor();
        int rowBgColor = (textColor & 0x00FFFFFF) | 0x12000000;
        int activeBgColor = (textColor & 0x00FFFFFF) | 0x28000000;
        int cornerRadius = dpToPx(context, 12);
        int rowMargin = dpToPx(context, 4);
        int rowPaddingH = dpToPx(context, 14);
        int rowPaddingV = dpToPx(context, 12);

        ScrollView scrollView = new ScrollView(context);
        LinearLayout listLayout = new LinearLayout(context);
        listLayout.setOrientation(LinearLayout.VERTICAL);
        listLayout.setPadding(dpToPx(context, 8), dpToPx(context, 4), dpToPx(context, 8), dpToPx(context, 4));
        scrollView.addView(listLayout);

        List<LinearLayout> orderedRows = new ArrayList<>(buttons.size());
        boolean[] isSettling = new boolean[1];
        for (NavButtonInfo info : buttons) {
            LinearLayout row = createRow(context, info, listLayout, orderedRows, isSettling, scrollView,
                    textColor, rowBgColor, activeBgColor, cornerRadius, rowMargin, rowPaddingH, rowPaddingV);
            orderedRows.add(row);
            listLayout.addView(row);
        }

        CharSequence title = getTitle();
        new CustomDialog.Builder(context)
                .setTitle(title != null ? title.toString() : str("morphe_music_navigation_buttons_order_title"))
                .addContent(scrollView)
                .setOkButton(str("morphe_music_navigation_buttons_order_save"), () -> {
                    List<String> orderedIds = new ArrayList<>(orderedRows.size());
                    for (LinearLayout row : orderedRows) {
                        if (row.getTag() instanceof NavButtonInfo info) {
                            orderedIds.add(info.id());
                        }
                    }
                    if (!orderedIds.equals(initialIds)) {
                        Settings.NAVIGATION_BUTTONS_ORDER.save(String.join(",", orderedIds));
                        AbstractPreferenceFragment.setRestartNeeded();
                        updateSummary();
                    }
                })
                .setCancelButton()
                .setNeutralButton(str("morphe_music_navigation_buttons_order_reset"), () -> {
                    if (!Settings.NAVIGATION_BUTTONS_ORDER.isSetToDefault()) {
                        Settings.NAVIGATION_BUTTONS_ORDER.resetToDefault();
                        AbstractPreferenceFragment.setRestartNeeded();
                        updateSummary();
                    }
                })
                .show();
    }

    @SuppressLint("ClickableViewAccessibility")
    private static LinearLayout createRow(Context context, NavButtonInfo info, LinearLayout parent,
                                          List<LinearLayout> orderedRows, boolean[] isSettling,
                                          ScrollView scrollView, int textColor, int normalBgColor,
                                          int activeBgColor, int cornerRadius, int margin, int padH, int padV) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setTag(info);
        row.setPadding(padH, padV, padH, padV);

        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.setMargins(0, margin, 0, margin);
        row.setLayoutParams(rowParams);

        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(cornerRadius);
        background.setColor(normalBgColor);
        row.setBackground(background);

        TextView labelView = new TextView(context);
        labelView.setText(info.label());
        labelView.setTextColor(textColor);
        labelView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        labelView.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(labelView);

        DragHandleView handle = new DragHandleView(context, textColor);
        int handleSize = dpToPx(context, 24);
        handle.setLayoutParams(new LinearLayout.LayoutParams(handleSize, handleSize));
        row.addView(handle);

        final float[] dragState = new float[3];
        final int[] initialTops = new int[orderedRows.size() + 8];

        row.setOnTouchListener((v, event) -> {
            int count = orderedRows.size();
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    if (isSettling[0]) return false;

                    scrollView.requestDisallowInterceptTouchEvent(true);
                    dragState[0] = event.getRawY();
                    dragState[1] = count > 0 ? parent.getChildAt(0).getTop() : 0f;
                    dragState[2] = v.getTop();

                    for (int i = 0; i < count && i < initialTops.length; i++) {
                        View child = parent.getChildAt(i);
                        child.animate().cancel();
                        child.setTranslationY(0f);
                        initialTops[i] = child.getTop();
                    }

                    v.setZ(dpToPx(context, 6));
                    v.animate()
                            .scaleX(1.02f)
                            .scaleY(1.02f)
                            .setDuration(120)
                            .start();
                    background.setColor(activeBgColor);
                    return true;
                }
                case MotionEvent.ACTION_MOVE -> {
                    float totalHeight = 0f;
                    for (LinearLayout item : orderedRows) {
                        totalHeight += item.getHeight() + margin * 2f;
                    }

                    float minTranslation = dragState[1] - dragState[2];
                    float maxTranslation = (dragState[1] + totalHeight - v.getHeight() - margin * 2f) - dragState[2];
                    float deltaY = Math.max(minTranslation, Math.min(maxTranslation, event.getRawY() - dragState[0]));
                    v.setTranslationY(deltaY);

                    float draggedCenterY = dragState[2] + deltaY + v.getHeight() / 2f;
                    int currentSlot = orderedRows.indexOf(row);

                    while (currentSlot > 0) {
                        LinearLayout above = orderedRows.get(currentSlot - 1);
                        float aboveCenterY = slotTopFor(orderedRows, currentSlot - 1, dragState[1], margin)
                                + above.getHeight() / 2f;
                        if (draggedCenterY >= aboveCenterY) break;

                        Collections.swap(orderedRows, currentSlot, currentSlot - 1);
                        animateRowToSlot(above, parent.indexOfChild(above), currentSlot,
                                orderedRows, initialTops, dragState[1], margin);
                        currentSlot--;
                    }

                    while (currentSlot < count - 1) {
                        LinearLayout below = orderedRows.get(currentSlot + 1);
                        float belowCenterY = slotTopFor(orderedRows, currentSlot + 1, dragState[1], margin)
                                + below.getHeight() / 2f;
                        if (draggedCenterY <= belowCenterY) break;

                        Collections.swap(orderedRows, currentSlot, currentSlot + 1);
                        animateRowToSlot(below, parent.indexOfChild(below), currentSlot,
                                orderedRows, initialTops, dragState[1], margin);
                        currentSlot++;
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    scrollView.requestDisallowInterceptTouchEvent(false);
                    isSettling[0] = true;

                    int finalSlot = orderedRows.indexOf(row);
                    float targetTop = slotTopFor(orderedRows, finalSlot, dragState[1], margin);
                    float targetTranslationY = targetTop - dragState[2];

                    v.animate()
                            .translationY(targetTranslationY)
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(150)
                            .withEndAction(() -> {
                                v.setZ(0f);
                                background.setColor(normalBgColor);
                                parent.removeAllViews();
                                for (LinearLayout item : orderedRows) {
                                    item.animate().cancel();
                                    item.setTranslationY(0f);
                                    item.setScaleX(1f);
                                    item.setScaleY(1f);
                                    parent.addView(item);
                                }
                                isSettling[0] = false;
                            })
                            .start();
                    return true;
                }
                default -> {
                    return false;
                }
            }
        });

        return row;
    }

    private static float slotTopFor(List<LinearLayout> orderedRows, int slotIndex, float baseTop, int margin) {
        float top = baseTop;
        for (int i = 0; i < slotIndex; i++) {
            top += orderedRows.get(i).getHeight() + margin * 2f;
        }
        return top;
    }

    private static void animateRowToSlot(LinearLayout targetRow, int initialIndex, int targetSlot,
                                         List<LinearLayout> orderedRows, int[] initialTops,
                                         float baseTop, int margin) {
        if (initialIndex < 0 || initialIndex >= initialTops.length) return;

        float targetTop = slotTopFor(orderedRows, targetSlot, baseTop, margin);
        float translationY = targetTop - initialTops[initialIndex];
        targetRow.animate()
                .translationY(translationY)
                .setDuration(150)
                .start();
    }

    private static int dpToPx(Context context, float dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, context.getResources().getDisplayMetrics()));
    }

    private static final class DragHandleView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        DragHandleView(Context context, int color) {
            super(context);
            paint.setColor((color & 0x00FFFFFF) | 0x88000000);
            paint.setStrokeWidth(dpToPx(context, 1.8f));
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            float left = w * 0.2f;
            float right = w * 0.8f;
            for (float y : new float[]{h * 0.33f, h * 0.5f, h * 0.67f}) {
                canvas.drawLine(left, y, right, y, paint);
            }
        }
    }
}
