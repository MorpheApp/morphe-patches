/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4374
 * https://github.com/MorpheApp/morphe-patches/pull/6591
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.settings.preference;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.shared.settings.preference.ColorPickerPreference.DISABLED_ALPHA;

import android.annotation.SuppressLint;
import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.shared.patches.ButtonsOrder;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.DragGrip;

/**
 * Sorts the buttons of a bar, such as the navigation bar, by dragging their handles.
 * The list has the buttons seen in the bar, so a button shows up after it was shown once,
 * such as after it was turned on by its setting.
 */
@SuppressWarnings("deprecation")
public abstract class ButtonsOrderPreference extends Preference {

    public ButtonsOrderPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    protected abstract StringSetting getOrderSetting();

    /**
     * @return The map of {@link ButtonsOrder#loadDiscovered}.
     */
    protected abstract Map<String, String> getDiscoveredButtons();

    /**
     * @return Ids of the buttons of the last bar, in their order. Empty if no bar was created yet.
     */
    protected abstract List<String> getShownButtons();

    /**
     * @param label The label the button was seen with.
     * @return The label to list the button with.
     */
    protected CharSequence getLabel(String id, String label) {
        return label;
    }

    /**
     * Called after the order setting is saved or reset.
     */
    protected void onOrderChanged() {
    }

    /**
     * @return The buttons seen, as id and label.
     */
    protected final Map<String, String> copyDiscoveredButtons() {
        Map<String, String> discoveredButtons = getDiscoveredButtons();
        synchronized (discoveredButtons) {
            return new LinkedHashMap<>(discoveredButtons);
        }
    }

    /**
     * @return The ids of the saved order, or of the buttons shown if the order of the server is used,
     *         then the other buttons in the order they were seen.
     */
    protected final List<String> getOrder(Map<String, String> discoveredButtons) {
        StringSetting setting = getOrderSetting();
        List<String> order = new ArrayList<>();
        for (String id : setting.get().isEmpty() ? getShownButtons() : Arrays.asList(setting.get().split(","))) {
            if (discoveredButtons.containsKey(id) && !order.contains(id)) {
                order.add(id);
            }
        }
        for (String id : discoveredButtons.keySet()) {
            if (!order.contains(id)) {
                order.add(id);
            }
        }
        return order;
    }

    @Override
    protected void onClick() {
        Context context = getContext();
        StringSetting setting = getOrderSetting();
        Map<String, String> discoveredButtons = copyDiscoveredButtons();
        List<String> shownButtons = getShownButtons();

        final int textColor = ThemeUtils.getDialogTextColor();
        LinearLayout rows = new LinearLayout(context);
        rows.setOrientation(LinearLayout.VERTICAL);
        for (String id : getOrder(discoveredButtons)) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setTag(id);

            TextView label = new TextView(context);
            label.setText(getLabel(id, discoveredButtons.get(id)));
            label.setTextColor(textColor);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            // Buttons that are not shown.
            if (!shownButtons.isEmpty() && !shownButtons.contains(id)) {
                label.setAlpha(DISABLED_ALPHA);
            }
            row.addView(label, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

            row.addView(createDragHandle(rows, row, textColor), new LinearLayout.LayoutParams(Dim.dp48, Dim.dp48));

            rows.addView(row);
        }

        CustomDialog dialog = new CustomDialog.Builder(context)
                .setTitle(getTitle())
                .setOkButton(() -> {
                    List<String> ids = new ArrayList<>(rows.getChildCount());
                    for (int i = 0, count = rows.getChildCount(); i < count; i++) {
                        ids.add((String) rows.getChildAt(i).getTag());
                    }
                    String newOrder = String.join(",", ids);
                    if (!newOrder.equals(setting.get())) {
                        setting.save(newOrder);
                        // The buttons are ordered when the bar is created.
                        AbstractPreferenceFragment.setRestartNeeded();
                        onOrderChanged();
                    }
                })
                .setCancelButton()
                .setNeutralButton(str("morphe_settings_reset"), () -> {
                    if (!setting.isSetToDefault()) {
                        setting.resetToDefault();
                        AbstractPreferenceFragment.setRestartNeeded();
                        onOrderChanged();
                    }
                })
                .build();

        dialog.addScrollableContent(rows);
        dialog.show();
    }

    /**
     * @return A grip that moves the row between the other rows of {@code rows} while it is dragged.
     */
    @SuppressLint("ClickableViewAccessibility")
    public static View createDragHandle(LinearLayout rows, View row, int color) {
        View handle = DragGrip.create(row.getContext(), color);
        // Finger position of the drag, moved by the height of each row the dragged row passes.
        final float[] dragStartY = new float[1];
        handle.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    row.getParent().requestDisallowInterceptTouchEvent(true);
                    dragStartY[0] = event.getRawY();
                    row.setAlpha(0.7f);
                }
                case MotionEvent.ACTION_MOVE -> {
                    float offset = event.getRawY() - dragStartY[0];
                    final int index = rows.indexOfChild(row);
                    // The other row is moved, because the dragged row would lose the touch
                    // if it's removed from the layout.
                    if (offset > 0 && index < rows.getChildCount() - 1) {
                        View next = rows.getChildAt(index + 1);
                        if (offset > next.getHeight() / 2f) {
                            rows.removeView(next);
                            rows.addView(next, index);
                            dragStartY[0] += next.getHeight();
                            offset -= next.getHeight();
                        }
                    } else if (offset < 0 && index > 0) {
                        View previous = rows.getChildAt(index - 1);
                        if (-offset > previous.getHeight() / 2f) {
                            rows.removeView(previous);
                            rows.addView(previous, index);
                            dragStartY[0] -= previous.getHeight();
                            offset += previous.getHeight();
                        }
                    }
                    row.setTranslationY(offset);
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    row.animate().translationY(0).setDuration(150).start();
                    row.setAlpha(1);
                }
                default -> {
                    return false;
                }
            }
            return true;
        });
        return handle;
    }
}
