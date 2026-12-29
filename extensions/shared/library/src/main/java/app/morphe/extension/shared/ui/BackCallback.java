/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui;

import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import androidx.annotation.RequiresApi;

/**
 * Handles Back before the app does. With predictive back, which depends on the Android version
 * and the app, Back is not sent as a key event, so a view that waits for the key never gets it.
 */
public final class BackCallback {

    private BackCallback() {
    }

    /**
     * Has no effect before Android 13, where Back is always a key event.
     *
     * @return Stops handling Back. Must be called, or the app does not get Back anymore.
     */
    public static Runnable register(Window window, Runnable onBack) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                ? PredictiveBack.register(window, onBack)
                : () -> {
                };
    }

    /**
     * Back closes an open keyboard first, but a registered callback gets it instead of the keyboard.
     *
     * @return If the keyboard was open.
     */
    public static boolean hideKeyboard(Window window) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false;
        View decorView = window.getDecorView();
        WindowInsets insets = decorView.getRootWindowInsets();
        if (insets == null || !insets.isVisible(WindowInsets.Type.ime())) return false;
        window.getContext().getSystemService(InputMethodManager.class)
                .hideSoftInputFromWindow(decorView.getWindowToken(), 0);
        return true;
    }

    // Separate class, as the types it uses do not exist on older Android versions.
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private static final class PredictiveBack {
        static Runnable register(Window window, Runnable onBack) {
            OnBackInvokedDispatcher dispatcher = window.getOnBackInvokedDispatcher();
            OnBackInvokedCallback callback = onBack::run;
            dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback);
            return () -> dispatcher.unregisterOnBackInvokedCallback(callback);
        }
    }
}
