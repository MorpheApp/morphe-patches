/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui;

import android.content.Context;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;

import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.theme.ThemeUtils;

/**
 * Picks one of a few options in a dialog, drawn like the lists of the settings dialogs
 * instead of with the radio buttons of the system theme.
 * A list is a rounded panel of rows with a checkmark. Chips are a row of pill buttons,
 * for two or three short options.
 */
public final class ChoiceGroup<T> {

    private static final int ID_SUMMARY = View.generateViewId();

    private final Context context;
    private final boolean chips;
    private Consumer<T> onPicked;
    private final LinearLayout layout;
    private final List<T> options = new ArrayList<>();
    private final List<View> views = new ArrayList<>();
    @Nullable
    private T checked;

    public static <T> ChoiceGroup<T> list(Context context) {
        return new ChoiceGroup<>(context, false, option -> {});
    }

    /**
     * @see #setOnPicked
     */
    public static <T> ChoiceGroup<T> list(Context context, Consumer<T> onPicked) {
        return new ChoiceGroup<>(context, false, onPicked);
    }

    public static <T> ChoiceGroup<T> chips(Context context) {
        return new ChoiceGroup<>(context, true, option -> {});
    }

    /**
     * @see #setOnPicked
     */
    public static <T> ChoiceGroup<T> chips(Context context, Consumer<T> onPicked) {
        return new ChoiceGroup<>(context, true, onPicked);
    }

    private ChoiceGroup(Context context, boolean chips, Consumer<T> onPicked) {
        this.context = context;
        this.chips = chips;
        this.onPicked = onPicked;

        layout = new LinearLayout(context);
        if (chips) {
            layout.setOrientation(LinearLayout.HORIZONTAL);
        } else {
            layout.setOrientation(LinearLayout.VERTICAL);
            layout.setPadding(0, Dim.dp4, 0, Dim.dp4);
            layout.setBackground(CustomDialog.createRoundedBackground(10, ThemeUtils.getEditTextBackground()));
            // Keeps the touch ripple of the first and last row inside the rounded corners.
            layout.setClipToOutline(true);
        }
    }

    /**
     * @param onPicked Called when the user picks an option, not when {@link #setChecked} does.
     *                 Also called for the option already checked, so a sheet can close on any tap.
     *                 It can check another option, such as the one checked before until a choice is confirmed.
     */
    public void setOnPicked(Consumer<T> onPicked) {
        this.onPicked = onPicked;
    }

    public View getView() {
        return layout;
    }

    /**
     * Replaces the options, and keeps the checked one if it is still one of them.
     *
     * @param newOptions The options, which may include null, such as for an option of none of the others.
     */
    public void setOptions(List<? extends T> newOptions, Function<? super T, ? extends CharSequence> label) {
        options.clear();
        views.clear();
        layout.removeAllViews();

        for (int i = 0, size = newOptions.size(); i < size; i++) {
            T option = newOptions.get(i);
            View view = chips ? createChip(label.apply(option), i) : createRow(label.apply(option));
            view.setOnClickListener(v -> pick(option));
            view.setAccessibilityDelegate(new OptionAccessibility());
            options.add(option);
            views.add(view);
        }
        update();
    }

    /**
     * Checks an option without calling the listener.
     */
    public void setChecked(@Nullable T option) {
        checked = option;
        update();
    }

    @Nullable
    public T getChecked() {
        return checked;
    }

    /**
     * Shows a dimmed text at the end of the row of a list, such as the size of the option.
     */
    public void setSummary(@Nullable T option, @Nullable CharSequence summary) {
        final int index = options.indexOf(option);
        if (chips || index < 0) return;

        TextView view = views.get(index).findViewById(ID_SUMMARY);
        view.setText(summary);
        view.setVisibility(TextUtils.isEmpty(summary) ? View.GONE : View.VISIBLE);
    }

    private void pick(T option) {
        checked = option;
        update();
        onPicked.accept(option);
    }

    private boolean isChecked(View view) {
        final int index = views.indexOf(view);
        return index >= 0 && Objects.equals(options.get(index), checked);
    }

    private void update() {
        for (View view : views) {
            final boolean isChecked = isChecked(view);
            if (chips) {
                TextView chip = (TextView) view;
                chip.setBackground(CustomDialog.createRoundedBackground(20, isChecked
                        ? ThemeUtils.getOkButtonBackgroundColor()
                        : ThemeUtils.getCancelOrNeutralButtonBackgroundColor()));
                chip.setTextColor(isChecked
                        ? ThemeUtils.getOkButtonTextColor()
                        : ThemeUtils.getCancelOrNeutralButtonTextColor());
            } else {
                view.findViewById(CustomDialogListPreference.ID_MORPHE_CHECK_ICON)
                        .setVisibility(isChecked ? View.VISIBLE : View.GONE);
                view.findViewById(CustomDialogListPreference.ID_MORPHE_CHECK_ICON_PLACEHOLDER)
                        .setVisibility(isChecked ? View.GONE : View.INVISIBLE);
            }
        }
    }

    private View createRow(CharSequence label) {
        final int textColor = ThemeUtils.getDialogTextColor();
        LinearLayout row = CustomDialogListPreference.createCheckedListItem(context);
        row.setMinimumHeight(Dim.dp48);
        row.setBackgroundResource(ThemeUtils.getThemeResourceId(
                context, android.R.attr.selectableItemBackground));

        TextView text = row.findViewById(CustomDialogListPreference.ID_MORPHE_ITEM_TEXT);
        text.setText(label);
        text.setTextColor(textColor);
        text.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        ImageView check = row.findViewById(CustomDialogListPreference.ID_MORPHE_CHECK_ICON);
        check.setColorFilter(textColor);

        TextView summary = new TextView(context);
        summary.setId(ID_SUMMARY);
        summary.setTextSize(14);
        summary.setTextColor(textColor);
        summary.setAlpha(0.7f);
        summary.setSingleLine(true);
        summary.setVisibility(View.GONE);
        LinearLayout.LayoutParams summaryParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        summaryParams.setMarginStart(Dim.dp8);
        row.addView(summary, summaryParams);

        layout.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    private View createChip(CharSequence label, int index) {
        TextView chip = new TextView(context);
        chip.setText(label);
        chip.setTextSize(14);
        chip.setGravity(Gravity.CENTER);
        chip.setSingleLine(true);
        chip.setEllipsize(TextUtils.TruncateAt.END);
        chip.setPadding(Dim.dp8, 0, Dim.dp8, 0);
        ViewAnimations.applyPressEffect(chip);

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, Dim.dp36, 1);
        if (index > 0) params.setMarginStart(Dim.dp8);
        layout.addView(chip, params);
        return chip;
    }

    private final class OptionAccessibility extends View.AccessibilityDelegate {
        // The boolean still works on Android 16, which only adds a partly checked state no option has.
        @SuppressWarnings("deprecation")
        @Override
        public void onInitializeAccessibilityNodeInfo(@NonNull View host, @NonNull AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(host, info);
            info.setClassName(RadioButton.class.getName());
            info.setCheckable(true);
            info.setChecked(isChecked(host));
        }
    }
}
