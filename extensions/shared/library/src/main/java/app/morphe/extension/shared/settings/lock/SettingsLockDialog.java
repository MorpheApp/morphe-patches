/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.settings.lock;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.lock.SettingsLockMode.UnlockMethod;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * Dialog controllers for unlocking protected settings and configuring the lock PIN.
 */
@SuppressWarnings("unused")
public final class SettingsLockDialog {

    private static final long COUNTDOWN_INTERVAL_MS = 1000L;
    private static final long KEYBOARD_SHOW_DELAY_MS = 100L;
    private static final float BODY_TEXT_SIZE_SP = 15f;
    private static final float ERROR_TEXT_SIZE_SP = 13f;

    @ColorInt
    private static final int ERROR_COLOR_DARK = 0xFFEF5350;
    @ColorInt
    private static final int ERROR_COLOR_LIGHT = 0xFFD32F2F;

    private SettingsLockDialog() {
    }

    /**
     * Shows the active unlock challenge (PIN, countdown delay, or both).
     * Never dismisses on wrong PIN and resets/pauses countdown if the activity is backgrounded.
     */
    public static void showUnlockDialog(@Nullable Activity activity,
                                        @Nullable String title,
                                        Runnable onUnlocked,
                                        @Nullable Runnable onCancelled) {
        try {
            Utils.verifyOnMainThread();
            if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
                if (onCancelled != null) {
                    onCancelled.run();
                }
                return;
            }
            if (!SettingsLockManager.isLockActive()) {
                onUnlocked.run();
                return;
            }

            UnlockMethod method = SettingsLockManager.getUnlockMethod();
            final boolean needsPin = method.requiresPin();
            final boolean needsDelay = method.requiresDelay();
            if (needsPin && !SettingsLockManager.hasPin()) {
                Logger.printException(() -> "PIN unlock requested without configured PIN");
                if (onCancelled != null) {
                    onCancelled.run();
                }
                return;
            }

            CharSequence dialogTitle = Utils.isNotEmpty(title)
                    ? title
                    : str("morphe_settings_lock_unlock_title");

            LinearLayout contentLayout = new LinearLayout(activity);
            contentLayout.setOrientation(LinearLayout.VERTICAL);

            int[] remainingSeconds = {needsDelay ? SettingsLockManager.getDelaySeconds() : 0};
            TextView countdownView = needsDelay
                    ? CustomDialog.createText(activity,
                    str("morphe_settings_lock_delay_message", remainingSeconds[0]),
                    BODY_TEXT_SIZE_SP)
                    : null;
            if (countdownView != null) {
                LinearLayout.LayoutParams countdownParams = fullWidthParams();
                if (needsPin) {
                    countdownParams.bottomMargin = Dim.dp12;
                }
                contentLayout.addView(countdownView, countdownParams);
            }

            EditText pinInput = needsPin ? createPinInput(activity, str("morphe_settings_lock_pin_hint")) : null;
            TextView errorView = createErrorTextView(activity);
            if (pinInput != null) {
                contentLayout.addView(pinInput, fullWidthParams());
                LinearLayout.LayoutParams errorParams = fullWidthParams();
                errorParams.topMargin = Dim.dp8;
                contentLayout.addView(errorView, errorParams);
                clearErrorOnTextChange(pinInput, errorView);
            }

            boolean[] unlocked = {false};
            boolean[] cancelledHandled = {false};
            Runnable notifyCancelled = () -> {
                if (!unlocked[0] && !cancelledHandled[0]) {
                    cancelledHandled[0] = true;
                    if (onCancelled != null) {
                        onCancelled.run();
                    }
                }
            };

            CustomDialog customDialog = new CustomDialog.Builder(activity)
                    .setTitle(dialogTitle)
                    .addContent(contentLayout, fullWidthParams())
                    .setOkButton(str("morphe_settings_lock_unlock_action"), () -> {})
                    .setCancelButton(notifyCancelled)
                    .build();

            Dialog dialog = customDialog.getDialog();
            dialog.setCanceledOnTouchOutside(false);

            Button okButton = customDialog.getOkButton();
            Handler handler = new Handler(Looper.getMainLooper());
            boolean[] activityPaused = {false};

            Runnable tickRunnable = new Runnable() {
                @Override
                public void run() {
                    if (!dialog.isShowing() || activityPaused[0]
                            || activity.isFinishing() || activity.isDestroyed()) {
                        return;
                    }
                    remainingSeconds[0]--;
                    if (remainingSeconds[0] > 0) {
                        if (countdownView != null) {
                            countdownView.setText(str("morphe_settings_lock_delay_message", remainingSeconds[0]));
                        }
                        handler.postDelayed(this, COUNTDOWN_INTERVAL_MS);
                    } else {
                        if (countdownView != null) {
                            countdownView.setText(str("morphe_settings_lock_delay_ready"));
                        }
                        if (okButton != null) {
                            CustomDialog.setEnabled(okButton, true);
                        }
                    }
                }
            };

            Application.ActivityLifecycleCallbacks lifecycleCallbacks = needsDelay
                    ? new Application.ActivityLifecycleCallbacks() {
                @Override
                public void onActivityCreated(@NonNull Activity a, @Nullable Bundle savedInstanceState) {}

                @Override
                public void onActivityStarted(@NonNull Activity a) {}

                @Override
                public void onActivityResumed(@NonNull Activity a) {
                    if (a == activity && activityPaused[0] && dialog.isShowing()) {
                        activityPaused[0] = false;
                        if (remainingSeconds[0] > 0) {
                            handler.removeCallbacks(tickRunnable);
                            handler.postDelayed(tickRunnable, COUNTDOWN_INTERVAL_MS);
                        }
                    }
                }

                @Override
                public void onActivityPaused(@NonNull Activity a) {
                    if (a == activity && dialog.isShowing() && remainingSeconds[0] > 0) {
                        activityPaused[0] = true;
                        handler.removeCallbacks(tickRunnable);
                        remainingSeconds[0] = SettingsLockManager.getDelaySeconds();
                        if (countdownView != null) {
                            countdownView.setText(str("morphe_settings_lock_delay_message", remainingSeconds[0]));
                        }
                        if (okButton != null) {
                            CustomDialog.setEnabled(okButton, false);
                        }
                    }
                }

                @Override
                public void onActivityStopped(@NonNull Activity a) {}

                @Override
                public void onActivitySaveInstanceState(@NonNull Activity a, @NonNull Bundle outState) {}

                @Override
                public void onActivityDestroyed(@NonNull Activity a) {}
            }
                    : null;

            Application application = activity.getApplication();
            if (needsDelay) {
                if (okButton != null) {
                    CustomDialog.setEnabled(okButton, false);
                }
                if (application != null) {
                    application.registerActivityLifecycleCallbacks(lifecycleCallbacks);
                }
            }

            if (okButton != null) {
                okButton.setOnClickListener(v -> {
                    if (needsDelay && remainingSeconds[0] > 0) {
                        return;
                    }
                    if (pinInput != null) {
                        String enteredPin = pinInput.getText().toString();
                        if (!SettingsLockManager.verifyPin(enteredPin)) {
                            errorView.setText(str("morphe_settings_lock_wrong_pin"));
                            errorView.setVisibility(View.VISIBLE);
                            pinInput.setText("");
                            pinInput.requestFocus();
                            return;
                        }
                    }
                    unlocked[0] = true;
                    dialog.dismiss();
                    onUnlocked.run();
                });

                if (pinInput != null) {
                    pinInput.setImeOptions(EditorInfo.IME_ACTION_DONE);
                    pinInput.setOnEditorActionListener((v, actionId, event) -> {
                        if (actionId == EditorInfo.IME_ACTION_DONE && okButton.isEnabled()) {
                            okButton.performClick();
                            return true;
                        }
                        return false;
                    });
                }
            }

            dialog.setOnShowListener(d -> {
                if (needsDelay) {
                    handler.postDelayed(tickRunnable, COUNTDOWN_INTERVAL_MS);
                }
                if (pinInput != null && !needsDelay) {
                    showKeyboardForInput(activity, pinInput);
                }
            });

            dialog.setOnDismissListener(d -> {
                handler.removeCallbacksAndMessages(null);
                if (application != null && lifecycleCallbacks != null) {
                    application.unregisterActivityLifecycleCallbacks(lifecycleCallbacks);
                }
                notifyCancelled.run();
            });

            customDialog.show();
        } catch (Exception ex) {
            Logger.printException(() -> "showUnlockDialog failure", ex);
            if (onCancelled != null) {
                onCancelled.run();
            }
        }
    }

    /**
     * Shows a dialog to set or change the lock PIN (4 to 16 characters, confirmed twice).
     */
    public static void showSetPinDialog(@Nullable Activity activity, Runnable onPinSaved) {
        try {
            Utils.verifyOnMainThread();
            if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
                return;
            }

            CharSequence title = str(SettingsLockManager.hasPin()
                    ? "morphe_settings_lock_change_pin_title"
                    : "morphe_settings_lock_set_pin_title");

            LinearLayout contentLayout = new LinearLayout(activity);
            contentLayout.setOrientation(LinearLayout.VERTICAL);

            EditText newPinInput = createPinInput(activity, str("morphe_settings_lock_new_pin_hint"));
            newPinInput.setImeOptions(EditorInfo.IME_ACTION_NEXT);
            contentLayout.addView(newPinInput, fullWidthParams());

            EditText confirmPinInput = createPinInput(activity, str("morphe_settings_lock_confirm_pin_hint"));
            confirmPinInput.setImeOptions(EditorInfo.IME_ACTION_DONE);
            LinearLayout.LayoutParams confirmParams = fullWidthParams();
            confirmParams.topMargin = Dim.dp12;
            contentLayout.addView(confirmPinInput, confirmParams);

            TextView errorView = createErrorTextView(activity);
            LinearLayout.LayoutParams errorParams = fullWidthParams();
            errorParams.topMargin = Dim.dp8;
            contentLayout.addView(errorView, errorParams);

            clearErrorOnTextChange(newPinInput, errorView);
            clearErrorOnTextChange(confirmPinInput, errorView);

            CustomDialog customDialog = new CustomDialog.Builder(activity)
                    .setTitle(title)
                    .addContent(contentLayout, fullWidthParams())
                    .setOkButton(str("morphe_settings_save"), () -> {})
                    .setCancelButton()
                    .build();

            Dialog dialog = customDialog.getDialog();
            Button okButton = customDialog.getOkButton();
            if (okButton != null) {
                okButton.setOnClickListener(v -> {
                    String newPin = newPinInput.getText().toString();
                    String confirmPin = confirmPinInput.getText().toString();

                    if (!SettingsLockCrypto.isValidPinFormat(newPin)) {
                        errorView.setText(str("morphe_settings_lock_pin_length_error",
                                SettingsLockCrypto.MIN_PIN_LENGTH,
                                SettingsLockCrypto.MAX_PIN_LENGTH));
                        errorView.setVisibility(View.VISIBLE);
                        newPinInput.requestFocus();
                        return;
                    }
                    if (!newPin.equals(confirmPin)) {
                        errorView.setText(str("morphe_settings_lock_pin_mismatch"));
                        errorView.setVisibility(View.VISIBLE);
                        confirmPinInput.setText("");
                        confirmPinInput.requestFocus();
                        return;
                    }

                    SettingsLockManager.savePin(newPin);
                    dialog.dismiss();
                    onPinSaved.run();
                });

                confirmPinInput.setOnEditorActionListener((v, actionId, event) -> {
                    if (actionId == EditorInfo.IME_ACTION_DONE) {
                        okButton.performClick();
                        return true;
                    }
                    return false;
                });
            }

            dialog.setOnShowListener(d -> showKeyboardForInput(activity, newPinInput));
            customDialog.show();
        } catch (Exception ex) {
            Logger.printException(() -> "showSetPinDialog failure", ex);
        }
    }

    private static EditText createPinInput(Context context, CharSequence hint) {
        EditText editText = CustomDialog.createEditText(context);
        editText.setHint(hint);
        editText.setAutofillHints((String) null);
        editText.setSingleLine(true);
        editText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        editText.setFilters(new InputFilter[]{
                new InputFilter.LengthFilter(SettingsLockCrypto.MAX_PIN_LENGTH)
        });
        return editText;
    }

    private static TextView createErrorTextView(Context context) {
        TextView errorView = CustomDialog.createSecondaryText(context, "", ERROR_TEXT_SIZE_SP);
        errorView.setTextColor(Utils.isDarkModeEnabled() ? ERROR_COLOR_DARK : ERROR_COLOR_LIGHT);
        errorView.setVisibility(View.GONE);
        return errorView;
    }

    private static void clearErrorOnTextChange(EditText input, TextView errorView) {
        input.addTextChangedListener(new TextWatcher() {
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
    }

    private static void showKeyboardForInput(Context context, EditText editText) {
        editText.postDelayed(() -> {
            editText.requestFocus();
            InputMethodManager imm = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.showSoftInput(editText, InputMethodManager.SHOW_IMPLICIT);
            }
        }, KEYBOARD_SHOW_DELAY_MS);
    }

    private static LinearLayout.LayoutParams fullWidthParams() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }
}
