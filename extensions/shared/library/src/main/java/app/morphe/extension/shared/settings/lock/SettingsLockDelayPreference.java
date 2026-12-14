/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.settings.lock;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;

import java.util.Arrays;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.SharedSettings;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.ui.ChoiceGroup;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * Delay duration preference supporting presets up to 7 days and a custom numeric + unit dialog
 * (5 seconds to 7 days), formatted with human-readable summaries.
 */
@SuppressWarnings({"unused", "deprecation"})
public class SettingsLockDelayPreference extends CustomDialogListPreference {

    public static final String CUSTOM_ENTRY_VALUE = "CUSTOM";

    private static final float ERROR_TEXT_SIZE_SP = 13f;

    @ColorInt
    private static final int ERROR_COLOR_DARK = 0xFFEF5350;
    @ColorInt
    private static final int ERROR_COLOR_LIGHT = 0xFFD32F2F;

    private enum DelayUnit {
        SECONDS("morphe_settings_lock_unit_seconds", 1L),
        MINUTES("morphe_settings_lock_unit_minutes", SettingsLockManager.SECONDS_PER_MINUTE),
        HOURS("morphe_settings_lock_unit_hours", SettingsLockManager.SECONDS_PER_HOUR),
        DAYS("morphe_settings_lock_unit_days", SettingsLockManager.SECONDS_PER_DAY);

        final String labelKey;
        final long multiplierSeconds;

        DelayUnit(String labelKey, long multiplierSeconds) {
            this.labelKey = labelKey;
            this.multiplierSeconds = multiplierSeconds;
        }
    }

    public SettingsLockDelayPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public SettingsLockDelayPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public SettingsLockDelayPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public SettingsLockDelayPreference(Context context) {
        super(context, SharedSettings.SETTINGS_LOCK_DELAY_SECONDS);
    }

    @Override
    public void updateFromSetting() {
        final int seconds = SettingsLockManager.getDelaySeconds();
        String currentText = String.valueOf(seconds);
        setValue(hasPresetValue(currentText) ? currentText : CUSTOM_ENTRY_VALUE);
        setSummary(SettingsLockManager.formatDuration(seconds));
        setEnabled(SharedSettings.SETTINGS_LOCK_DELAY_SECONDS.isAvailable());
    }

    @Override
    protected void showDialog(@Nullable Bundle state) {
        try {
            CharSequence[] entryValues = getEntryValues();
            CharSequence[] entries = getEntriesForDialog();
            if (entryValues == null || entries == null) {
                return;
            }

            Dialog dialog = createListDialog(
                    getContext(),
                    getTitle() != null ? getTitle().toString() : "",
                    entries,
                    entryValues,
                    getValue(),
                    position -> {
                        if (position < 0 || position >= entryValues.length) {
                            return;
                        }
                        String selectedValue = entryValues[position].toString();
                        if (CUSTOM_ENTRY_VALUE.equals(selectedValue)) {
                            showCustomDurationDialog();
                            return;
                        }
                        final int seconds = SettingsLockManager.clampDelaySeconds(Integer.parseInt(selectedValue));
                        SharedSettings.SETTINGS_LOCK_DELAY_SECONDS.save(seconds);
                        SettingsLockPreferences.refreshAll();
                    }
            );
            dialog.setOnDismissListener(d -> clearHighlightedEntriesForDialog());
            dialog.show();
        } catch (Exception ex) {
            Logger.printException(() -> "showDialog failure", ex);
        }
    }

    private boolean hasPresetValue(String value) {
        CharSequence[] entryValues = getEntryValues();
        if (entryValues == null) {
            return false;
        }
        for (CharSequence entryValue : entryValues) {
            if (entryValue != null
                    && !CUSTOM_ENTRY_VALUE.equals(entryValue.toString())
                    && value.equals(entryValue.toString())) {
                return true;
            }
        }
        return false;
    }

    private void showCustomDurationDialog() {
        try {
            Activity activity = SettingsLockPreferences.resolveActivity(getContext());
            Context dialogContext = activity != null ? activity : getContext();
            if (activity != null && (activity.isFinishing() || activity.isDestroyed())) {
                return;
            }

            final int currentSeconds = SettingsLockManager.getDelaySeconds();
            DelayUnit initialUnit = bestUnitFor(currentSeconds);
            final long initialAmount = currentSeconds / initialUnit.multiplierSeconds;

            LinearLayout contentLayout = new LinearLayout(dialogContext);
            contentLayout.setOrientation(LinearLayout.VERTICAL);

            EditText valueInput = CustomDialog.createEditText(dialogContext);
            valueInput.setHint(str("morphe_settings_lock_custom_delay_hint"));
            valueInput.setInputType(InputType.TYPE_CLASS_NUMBER);
            valueInput.setSingleLine(true);
            valueInput.setImeOptions(EditorInfo.IME_ACTION_DONE);
            valueInput.setText(String.valueOf(initialAmount));
            valueInput.setSelection(valueInput.getText().length());
            contentLayout.addView(valueInput, fullWidthParams());

            ChoiceGroup<DelayUnit> unitGroup = ChoiceGroup.list(dialogContext);
            unitGroup.setOptions(Arrays.asList(DelayUnit.values()), unit -> str(unit.labelKey));
            unitGroup.setChecked(initialUnit);
            LinearLayout.LayoutParams unitParams = fullWidthParams();
            unitParams.topMargin = Dim.dp12;
            contentLayout.addView(unitGroup.getView(), unitParams);

            TextView errorView = CustomDialog.createSecondaryText(dialogContext, "", ERROR_TEXT_SIZE_SP);
            errorView.setTextColor(Utils.isDarkModeEnabled() ? ERROR_COLOR_DARK : ERROR_COLOR_LIGHT);
            errorView.setVisibility(View.GONE);
            LinearLayout.LayoutParams errorParams = fullWidthParams();
            errorParams.topMargin = Dim.dp8;
            contentLayout.addView(errorView, errorParams);

            valueInput.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                    if (errorView.getVisibility() == View.VISIBLE) {
                        errorView.setVisibility(View.GONE);
                    }
                }

                @Override
                public void afterTextChanged(Editable s) {}
            });
            unitGroup.setOnPicked(unit -> {
                if (errorView.getVisibility() == View.VISIBLE) {
                    errorView.setVisibility(View.GONE);
                }
            });

            CustomDialog customDialog = new CustomDialog.Builder(dialogContext)
                    .setTitle(str("morphe_settings_lock_custom_delay_title"))
                    .addContent(contentLayout, fullWidthParams())
                    .setOkButton(str("morphe_settings_save"), () -> {})
                    .setCancelButton()
                    .build();

            Dialog dialog = customDialog.getDialog();
            Button okButton = customDialog.getOkButton();
            if (okButton != null) {
                okButton.setOnClickListener(v -> {
                    DelayUnit selectedUnit = unitGroup.getChecked();
                    if (selectedUnit == null) {
                        selectedUnit = DelayUnit.SECONDS;
                    }
                    final long totalSeconds = parseTotalSeconds(
                            valueInput.getText().toString().trim(), selectedUnit);
                    if (totalSeconds < SettingsLockManager.MIN_DELAY_SECONDS
                            || totalSeconds > SettingsLockManager.MAX_DELAY_SECONDS) {
                        errorView.setText(str("morphe_settings_lock_custom_delay_error",
                                SettingsLockManager.formatDuration(SettingsLockManager.MIN_DELAY_SECONDS),
                                SettingsLockManager.formatDuration(SettingsLockManager.MAX_DELAY_SECONDS)));
                        errorView.setVisibility(View.VISIBLE);
                        valueInput.requestFocus();
                        return;
                    }

                    SharedSettings.SETTINGS_LOCK_DELAY_SECONDS.save((int) totalSeconds);
                    dialog.dismiss();
                    SettingsLockPreferences.refreshAll();
                });

                valueInput.setOnEditorActionListener((v, actionId, event) -> {
                    if (actionId == EditorInfo.IME_ACTION_DONE) {
                        okButton.performClick();
                        return true;
                    }
                    return false;
                });
            }

            customDialog.show();
        } catch (Exception ex) {
            Logger.printException(() -> "showCustomDurationDialog failure", ex);
        }
    }

    private static DelayUnit bestUnitFor(int seconds) {
        if (seconds % SettingsLockManager.SECONDS_PER_DAY == 0L) {
            return DelayUnit.DAYS;
        }
        if (seconds % SettingsLockManager.SECONDS_PER_HOUR == 0L) {
            return DelayUnit.HOURS;
        }
        if (seconds % SettingsLockManager.SECONDS_PER_MINUTE == 0L) {
            return DelayUnit.MINUTES;
        }
        return DelayUnit.SECONDS;
    }

    private static long parseTotalSeconds(String input, DelayUnit unit) {
        if (input.isEmpty()) {
            return -1L;
        }
        for (int i = 0, len = input.length(); i < len; i++) {
            final char ch = input.charAt(i);
            if (ch < '0' || ch > '9') {
                return -1L;
            }
        }
        if (input.length() > 10) {
            return SettingsLockManager.MAX_DELAY_SECONDS + 1L;
        }
        try {
            final long amount = Long.parseLong(input);
            if (amount <= 0L) {
                return -1L;
            }
            if (amount > SettingsLockManager.MAX_DELAY_SECONDS / unit.multiplierSeconds) {
                return SettingsLockManager.MAX_DELAY_SECONDS + 1L;
            }
            return amount * unit.multiplierSeconds;
        } catch (NumberFormatException ex) {
            Logger.printException(() -> "Invalid custom delay input: " + input, ex);
            return -1L;
        }
    }

    private static LinearLayout.LayoutParams fullWidthParams() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }
}
