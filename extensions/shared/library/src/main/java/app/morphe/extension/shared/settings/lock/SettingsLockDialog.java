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
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.lock.SettingsLockManager.PendingUnlockStatus;
import app.morphe.extension.shared.settings.lock.SettingsLockMode.UnlockMethod;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.ViewAnimations;

/**
 * Dialog controllers for unlocking protected settings (in-app numeric keypad, short live
 * countdown, or persistent long-delay timers) and configuring the lock PIN.
 */
@SuppressWarnings("unused")
public final class SettingsLockDialog {

    private static final long COUNTDOWN_INTERVAL_MS = 1000L;
    private static final float BODY_TEXT_SIZE_SP = 15f;
    private static final float ERROR_TEXT_SIZE_SP = 13f;
    private static final float INDICATOR_HINT_SIZE_SP = 15f;
    private static final float INDICATOR_DOT_SIZE_SP = 22f;
    private static final float KEY_DIGIT_SIZE_SP = 18f;
    private static final float KEY_ACTION_SIZE_SP = 14f;
    private static final int KEY_CORNER_RADIUS_DP = 12;
    private static final int RIPPLE_ALPHA = 0x26;

    private static final String SYMBOL_BULLET = "\u2022";
    private static final String SYMBOL_BACKSPACE = "\u232B";

    @ColorInt
    private static final int ERROR_COLOR_DARK = 0xFFEF5350;
    @ColorInt
    private static final int ERROR_COLOR_LIGHT = 0xFFD32F2F;

    private SettingsLockDialog() {
    }

    /**
     * Shows the active unlock challenge for the main lock screen key.
     */
    public static void showUnlockDialog(@Nullable Activity activity,
                                        @Nullable String title,
                                        Runnable onUnlocked,
                                        @Nullable Runnable onCancelled) {
        showUnlockDialog(activity, title, SettingsLockManager.LOCK_SCREEN_KEY, onUnlocked, onCancelled);
    }

    /**
     * Shows the active unlock challenge (in-app numeric PIN keypad, short live countdown,
     * persistent timer for long delays, or a combination) for {@code targetKey}.
     */
    public static void showUnlockDialog(@Nullable Activity activity,
                                        @Nullable String title,
                                        @Nullable String targetKey,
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

            String normalizedKey = SettingsLockManager.normalizeKey(targetKey);
            String pendingKey = normalizedKey != null ? normalizedKey : SettingsLockManager.LOCK_SCREEN_KEY;
            boolean needsShortDelay = needsDelay;
            boolean clearPendingOnSuccess = false;

            if (needsDelay && SettingsLockManager.isPersistentDelay()) {
                PendingUnlockStatus status = SettingsLockManager.getPendingUnlockStatus(pendingKey);
                if (status == PendingUnlockStatus.NONE) {
                    showStartTimerDialog(activity, dialogTitle, pendingKey, onCancelled);
                    return;
                }
                if (status == PendingUnlockStatus.PENDING) {
                    showPendingTimerDialog(activity, dialogTitle, pendingKey, needsPin, onUnlocked, onCancelled);
                    return;
                }
                // ELAPSED.
                if (!needsPin) {
                    SettingsLockManager.clearPendingUnlock(pendingKey);
                    onUnlocked.run();
                    return;
                }
                needsShortDelay = false;
                clearPendingOnSuccess = true;
            }

            showShortDelayOrPinDialog(
                    activity,
                    dialogTitle,
                    pendingKey,
                    needsPin,
                    needsShortDelay,
                    clearPendingOnSuccess,
                    onUnlocked,
                    onCancelled);
        } catch (Exception ex) {
            Logger.printException(() -> "showUnlockDialog failure", ex);
            if (onCancelled != null) {
                onCancelled.run();
            }
        }
    }

    private static void showStartTimerDialog(Activity activity,
                                             CharSequence dialogTitle,
                                             String pendingKey,
                                             @Nullable Runnable onCancelled) {
        String formattedDuration = SettingsLockManager.formatDuration(SettingsLockManager.getDelaySeconds());
        boolean[] cancelledHandled = {false};
        Runnable notifyCancelled = () -> {
            if (!cancelledHandled[0]) {
                cancelledHandled[0] = true;
                if (onCancelled != null) {
                    onCancelled.run();
                }
            }
        };

        CustomDialog customDialog = new CustomDialog.Builder(activity)
                .setTitle(dialogTitle)
                .setMessage(str("morphe_settings_lock_timer_prompt", formattedDuration))
                .setOkButton(str("morphe_settings_lock_start_timer"), () -> {
                    SettingsLockManager.startPendingUnlock(pendingKey);
                    Utils.showToastShort(str("morphe_settings_lock_timer_started", formattedDuration));
                })
                .setCancelButton(notifyCancelled)
                .build();

        Dialog dialog = customDialog.getDialog();
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnDismissListener(d -> notifyCancelled.run());
        customDialog.show();
    }

    private static void showPendingTimerDialog(Activity activity,
                                               CharSequence dialogTitle,
                                               String pendingKey,
                                               boolean needsPin,
                                               Runnable onUnlocked,
                                               @Nullable Runnable onCancelled) {
        final long initialRemainingMs = Math.max(1L,
                SettingsLockManager.getPendingUnlockRemainingMs(pendingKey));
        final long initialRemainingSec = (initialRemainingMs + 999L) / 1000L;

        TextView countdownView = CustomDialog.createText(
                activity,
                str("morphe_settings_lock_timer_remaining", SettingsLockManager.formatDuration(initialRemainingSec)),
                BODY_TEXT_SIZE_SP);
        countdownView.setGravity(Gravity.CENTER);

        boolean[] transitionHandled = {false};
        boolean[] cancelledHandled = {false};
        Runnable notifyCancelled = () -> {
            if (!transitionHandled[0] && !cancelledHandled[0]) {
                cancelledHandled[0] = true;
                if (onCancelled != null) {
                    onCancelled.run();
                }
            }
        };

        CustomDialog customDialog = new CustomDialog.Builder(activity)
                .setTitle(dialogTitle)
                .addContent(countdownView, fullWidthParams())
                .setCancelButton(str("morphe_settings_close"), notifyCancelled)
                .setNeutralButton(str("morphe_settings_lock_cancel_timer"), () -> {
                    SettingsLockManager.clearPendingUnlock(pendingKey);
                    Utils.showToastShort(str("morphe_settings_lock_timer_canceled"));
                    notifyCancelled.run();
                })
                .build();

        Dialog dialog = customDialog.getDialog();
        dialog.setCanceledOnTouchOutside(false);

        Handler handler = new Handler(Looper.getMainLooper());
        Runnable tickRunnable = new Runnable() {
            @Override
            public void run() {
                if (!dialog.isShowing() || activity.isFinishing() || activity.isDestroyed()) {
                    return;
                }
                final long remainingMs = SettingsLockManager.getPendingUnlockRemainingMs(pendingKey);
                if (remainingMs <= 0L) {
                    transitionHandled[0] = true;
                    dialog.dismiss();
                    if (!needsPin) {
                        SettingsLockManager.clearPendingUnlock(pendingKey);
                        onUnlocked.run();
                    } else {
                        showUnlockDialog(activity, dialogTitle.toString(), pendingKey, onUnlocked, onCancelled);
                    }
                    return;
                }
                final long remainingSec = (remainingMs + 999L) / 1000L;
                countdownView.setText(str("morphe_settings_lock_timer_remaining",
                        SettingsLockManager.formatDuration(remainingSec)));
                handler.postDelayed(this, COUNTDOWN_INTERVAL_MS);
            }
        };

        dialog.setOnShowListener(d -> handler.postDelayed(tickRunnable, COUNTDOWN_INTERVAL_MS));
        dialog.setOnDismissListener(d -> {
            handler.removeCallbacksAndMessages(null);
            notifyCancelled.run();
        });
        customDialog.show();
    }

    private static void showShortDelayOrPinDialog(Activity activity,
                                                  CharSequence dialogTitle,
                                                  String pendingKey,
                                                  boolean needsPin,
                                                  boolean needsDelay,
                                                  boolean clearPendingOnSuccess,
                                                  Runnable onUnlocked,
                                                  @Nullable Runnable onCancelled) {
        LinearLayout contentLayout = new LinearLayout(activity);
        contentLayout.setOrientation(LinearLayout.VERTICAL);

        int[] remainingSeconds = {needsDelay ? SettingsLockManager.getDelaySeconds() : 0};
        TextView countdownView = needsDelay
                ? CustomDialog.createText(activity,
                str("morphe_settings_lock_delay_message", remainingSeconds[0]),
                BODY_TEXT_SIZE_SP)
                : null;
        if (countdownView != null) {
            countdownView.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams countdownParams = fullWidthParams();
            if (needsPin) {
                countdownParams.bottomMargin = Dim.dp12;
            }
            contentLayout.addView(countdownView, countdownParams);
        }

        PinKeypadView keypad = needsPin ? new PinKeypadView(activity) : null;
        if (keypad != null) {
            contentLayout.addView(keypad.root, fullWidthParams());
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

        Consumer<Boolean> tryUnlock = showErrorOnMismatch -> {
            if (unlocked[0] || (needsDelay && remainingSeconds[0] > 0)) {
                return;
            }
            if (keypad != null) {
                String enteredPin = keypad.getPin();
                if (!SettingsLockManager.verifyPin(enteredPin)) {
                    if (showErrorOnMismatch || enteredPin.length() >= SettingsLockCrypto.MAX_PIN_LENGTH) {
                        keypad.clear();
                        keypad.showError(str("morphe_settings_lock_wrong_pin"));
                    }
                    return;
                }
            }
            if (clearPendingOnSuccess) {
                SettingsLockManager.clearPendingUnlock(pendingKey);
            }
            unlocked[0] = true;
            dialog.dismiss();
            onUnlocked.run();
        };

        if (keypad != null) {
            keypad.setOnDigitEntered(pin -> {
                if (pin.length() >= SettingsLockCrypto.MIN_PIN_LENGTH) {
                    tryUnlock.accept(false);
                }
            });
        }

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
                    if (keypad != null && keypad.getPin().length() >= SettingsLockCrypto.MIN_PIN_LENGTH) {
                        tryUnlock.accept(false);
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
            okButton.setOnClickListener(v -> tryUnlock.accept(true));
        }

        dialog.setOnShowListener(d -> {
            if (needsDelay) {
                handler.postDelayed(tickRunnable, COUNTDOWN_INTERVAL_MS);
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
    }

    /**
     * Shows a two-step dialog with the in-app numeric keypad to set or change the lock PIN
     * (4 to 16 digits, confirmed twice).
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

            TextView stepPrompt = CustomDialog.createSecondaryText(
                    activity,
                    str("morphe_settings_lock_enter_new_pin"),
                    BODY_TEXT_SIZE_SP);
            stepPrompt.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams promptParams = fullWidthParams();
            promptParams.bottomMargin = Dim.dp12;
            contentLayout.addView(stepPrompt, promptParams);

            PinKeypadView keypad = new PinKeypadView(activity);
            contentLayout.addView(keypad.root, fullWidthParams());

            boolean[] confirmingStep = {false};
            String[] firstPin = {""};

            CustomDialog customDialog = new CustomDialog.Builder(activity)
                    .setTitle(title)
                    .addContent(contentLayout, fullWidthParams())
                    .setOkButton(str("morphe_settings_lock_next"), () -> {})
                    .setCancelButton()
                    .setNeutralButton(str("morphe_settings_lock_back"), () -> {})
                    .keepOpenOnNeutralClick()
                    .build();

            Dialog dialog = customDialog.getDialog();
            Button okButton = customDialog.getOkButton();
            Button backButton = customDialog.getNeutralButton();
            if (backButton != null) {
                backButton.setVisibility(View.GONE);
                backButton.setOnClickListener(v -> {
                    confirmingStep[0] = false;
                    firstPin[0] = "";
                    keypad.clear();
                    stepPrompt.setText(str("morphe_settings_lock_enter_new_pin"));
                    if (okButton != null) {
                        okButton.setText(str("morphe_settings_lock_next"));
                    }
                    backButton.setVisibility(View.GONE);
                });
            }

            if (okButton != null) {
                okButton.setOnClickListener(v -> {
                    String enteredPin = keypad.getPin();
                    if (!confirmingStep[0]) {
                        if (!SettingsLockCrypto.isValidPinFormat(enteredPin)) {
                            keypad.showError(str("morphe_settings_lock_pin_length_error",
                                    SettingsLockCrypto.MIN_PIN_LENGTH,
                                    SettingsLockCrypto.MAX_PIN_LENGTH));
                            return;
                        }
                        firstPin[0] = enteredPin;
                        confirmingStep[0] = true;
                        keypad.clear();
                        stepPrompt.setText(str("morphe_settings_lock_confirm_pin_prompt"));
                        okButton.setText(str("morphe_settings_save"));
                        if (backButton != null) {
                            backButton.setVisibility(View.VISIBLE);
                        }
                        return;
                    }

                    if (!firstPin[0].equals(enteredPin)) {
                        keypad.clear();
                        keypad.showError(str("morphe_settings_lock_pin_mismatch"));
                        return;
                    }

                    SettingsLockManager.savePin(enteredPin);
                    dialog.dismiss();
                    onPinSaved.run();
                });
            }

            customDialog.show();
        } catch (Exception ex) {
            Logger.printException(() -> "showSetPinDialog failure", ex);
        }
    }

    private static final class PinKeypadView {
        final LinearLayout root;
        private final TextView indicatorView;
        private final TextView errorView;
        private final StringBuilder pinBuffer = new StringBuilder();
        @Nullable
        private Consumer<String> onDigitEntered;

        PinKeypadView(Context context) {
            root = new LinearLayout(context);
            root.setOrientation(LinearLayout.VERTICAL);

            indicatorView = new TextView(context);
            indicatorView.setMinHeight(Dim.dp48);
            indicatorView.setGravity(Gravity.CENTER);
            indicatorView.setSingleLine(true);
            indicatorView.setPadding(Dim.dp12, Dim.dp8, Dim.dp12, Dim.dp8);
            indicatorView.setBackground(CustomDialog.createCardBackground());
            indicatorView.setClipToOutline(true);
            root.addView(indicatorView, fullWidthParams());

            errorView = createErrorTextView(context);
            errorView.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams errorParams = fullWidthParams();
            errorParams.topMargin = Dim.dp8;
            root.addView(errorView, errorParams);

            LinearLayout keypadGrid = new LinearLayout(context);
            keypadGrid.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams gridParams = fullWidthParams();
            gridParams.topMargin = Dim.dp12;
            root.addView(keypadGrid, gridParams);

            keypadGrid.addView(createDigitRow(context, "1", "2", "3", false));
            keypadGrid.addView(createDigitRow(context, "4", "5", "6", true));
            keypadGrid.addView(createDigitRow(context, "7", "8", "9", true));
            keypadGrid.addView(createBottomRow(context), rowParams(true));

            updateIndicator();
        }

        void setOnDigitEntered(@Nullable Consumer<String> onDigitEntered) {
            this.onDigitEntered = onDigitEntered;
        }

        String getPin() {
            return pinBuffer.toString();
        }

        void clear() {
            pinBuffer.setLength(0);
            errorView.setVisibility(View.GONE);
            updateIndicator();
        }

        void showError(CharSequence message) {
            errorView.setText(message);
            errorView.setVisibility(View.VISIBLE);
        }

        private LinearLayout createDigitRow(Context context, String d1, String d2, String d3, boolean topMargin) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setLayoutParams(rowParams(topMargin));

            row.addView(createDigitKey(context, d1), keyParams(false));
            row.addView(createDigitKey(context, d2), keyParams(true));
            row.addView(createDigitKey(context, d3), keyParams(true));
            return row;
        }

        private LinearLayout createBottomRow(Context context) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);

            Button clearKey = createKeyButton(context, str("morphe_settings_clear"), false, this::clear);
            Button zeroKey = createDigitKey(context, "0");
            Button backspaceKey = createKeyButton(context, SYMBOL_BACKSPACE, true, () -> {
                if (pinBuffer.length() > 0) {
                    pinBuffer.deleteCharAt(pinBuffer.length() - 1);
                    errorView.setVisibility(View.GONE);
                    updateIndicator();
                }
            });
            backspaceKey.setContentDescription(str("morphe_settings_lock_backspace"));

            row.addView(clearKey, keyParams(false));
            row.addView(zeroKey, keyParams(true));
            row.addView(backspaceKey, keyParams(true));
            return row;
        }

        private Button createDigitKey(Context context, String digit) {
            return createKeyButton(context, digit, true, () -> {
                if (pinBuffer.length() < SettingsLockCrypto.MAX_PIN_LENGTH) {
                    pinBuffer.append(digit);
                    errorView.setVisibility(View.GONE);
                    updateIndicator();
                    if (onDigitEntered != null) {
                        onDigitEntered.accept(pinBuffer.toString());
                    }
                }
            });
        }

        private Button createKeyButton(Context context, CharSequence label, boolean largeBold, Runnable onClick) {
            Button button = new Button(context, null, 0);
            button.setText(label);
            button.setTextSize(largeBold ? KEY_DIGIT_SIZE_SP : KEY_ACTION_SIZE_SP);
            button.setTypeface(largeBold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            button.setAllCaps(false);
            button.setSingleLine(true);
            button.setEllipsize(TextUtils.TruncateAt.END);
            button.setGravity(Gravity.CENTER);
            button.setPadding(Dim.dp4, 0, Dim.dp4, 0);
            button.setMinWidth(0);
            button.setMinimumWidth(0);
            button.setTextColor(ThemeUtils.getCancelOrNeutralButtonTextColor());

            Drawable baseBg = CustomDialog.createRoundedBackground(
                    KEY_CORNER_RADIUS_DP, ThemeUtils.getCancelOrNeutralButtonBackgroundColor());
            int rippleColor = Utils.withAlpha(ThemeUtils.getDialogTextColor(), RIPPLE_ALPHA);
            button.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), baseBg, null));
            ViewAnimations.applyPressEffect(button);
            button.setOnClickListener(v -> onClick.run());
            return button;
        }

        private void updateIndicator() {
            final int count = pinBuffer.length();
            if (count == 0) {
                indicatorView.setText(str("morphe_settings_lock_pin_hint"));
                indicatorView.setTextSize(INDICATOR_HINT_SIZE_SP);
                indicatorView.setTypeface(Typeface.DEFAULT);
                indicatorView.setTextColor(ThemeUtils.getDialogSecondaryTextColor());
                return;
            }
            StringBuilder dots = new StringBuilder(count * 2);
            for (int i = 0; i < count; i++) {
                if (i > 0) {
                    dots.append(' ');
                }
                dots.append(SYMBOL_BULLET);
            }
            indicatorView.setText(dots.toString());
            indicatorView.setTextSize(INDICATOR_DOT_SIZE_SP);
            indicatorView.setTypeface(Typeface.DEFAULT_BOLD);
            indicatorView.setTextColor(ThemeUtils.getDialogTextColor());
        }

        private static LinearLayout.LayoutParams rowParams(boolean topMargin) {
            LinearLayout.LayoutParams params = fullWidthParams();
            if (topMargin) {
                params.topMargin = Dim.dp8;
            }
            return params;
        }

        private static LinearLayout.LayoutParams keyParams(boolean startMargin) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, Dim.dp48, 1.0f);
            if (startMargin) {
                params.setMarginStart(Dim.dp8);
            }
            return params;
        }
    }

    private static TextView createErrorTextView(Context context) {
        TextView errorView = CustomDialog.createSecondaryText(context, "", ERROR_TEXT_SIZE_SP);
        errorView.setTextColor(Utils.isDarkModeEnabled() ? ERROR_COLOR_DARK : ERROR_COLOR_LIGHT);
        errorView.setVisibility(View.GONE);
        return errorView;
    }

    private static LinearLayout.LayoutParams fullWidthParams() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }
}
