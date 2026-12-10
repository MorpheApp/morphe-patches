/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3114
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.series;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;

import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;

/** Small native-view sheet using the host palette and standard Android accessibility. */
final class NativeSheet {
    final Dialog dialog;
    private Runnable dismissed = () -> {};

    void onDismiss(Runnable listener) {
        dismissed = listener;
    }

    final LinearLayout body, footer;

    NativeSheet(Context context, String title) {
        LinearLayout panel = SheetBottomDialog.createMainLayout(context, null);
        SheetBottomDialog.setContentPadding(panel);
        panel.addView(SheetBottomDialog.createTitle(context, UiText.get(title), HistoryUi.foreground()));
        body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(context);
        scroll.addView(body);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, -2, 1));
        footer = new LinearLayout(context);
        footer.setPadding(0, Dim.dp16, 0, 0);
        panel.addView(footer);
        dialog = SheetBottomDialog.createSlideDialog(context, panel);
        Activity owner = HistoryUi.activity(context);
        if (owner != null) {
            dialog.setOwnerActivity(owner);
            Application.ActivityLifecycleCallbacks lifecycle = new Application.ActivityLifecycleCallbacks() {
                public void onActivityDestroyed(@NonNull Activity a) {
                    if (a == owner) dialog.dismiss();
                }

                public void onActivityCreated(
                        @NonNull Activity a, Bundle b) {
                }

                public void onActivityStarted(@NonNull Activity a) {
                }

                public void onActivityResumed(@NonNull Activity a) {
                }

                public void onActivityPaused(@NonNull Activity a) {
                }

                public void onActivityStopped(@NonNull Activity a) {
                }

                public void onActivitySaveInstanceState(
                        @NonNull Activity a, @NonNull Bundle b) {
                }
            };
            dialog.setOnShowListener(d ->
                    owner.getApplication().registerActivityLifecycleCallbacks(lifecycle));
            dialog.setOnDismissListener(d -> {
                owner.getApplication().unregisterActivityLifecycleCallbacks(lifecycle);
                dismissed.run();
            });
        } else {
            dialog.setOnDismissListener(d -> dismissed.run());
        }
    }

    TextView message(String text) {
        TextView label = text(body.getContext(), text, 14);
        label.setTextColor(HistoryUi.secondary());
        body.addView(label);
        return label;
    }

    /**
     * Adds a button below the content, as wide as the others, like the buttons of a dialog.
     */
    TextView action(String title, Runnable work, boolean primary) {
        Context context = body.getContext();
        Button button = primary
                ? CustomDialog.createAccentButton(context, UiText.get(title), work)
                : CustomDialog.createButton(context, UiText.get(title), work);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, Dim.dp36, 1);
        if (footer.getChildCount() > 0) params.setMarginStart(Dim.dp8);
        footer.addView(button, params);
        return button;
    }

    void show() {
        dialog.show();
    }

    static TextView text(Context c, String title, int size) {
        TextView text = new TextView(c);
        text.setText(UiText.get(title));
        text.setTextColor(HistoryUi.foreground());
        text.setTextSize(size);
        text.setPadding(0, HistoryUi.dp(8), 0, HistoryUi.dp(8));
        return text;
    }

    static TextView button(Context c, String title, Runnable work, boolean primary) {
        TextView button = text(c, title, 14);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(HistoryUi.dp(48));
        button.setPadding(HistoryUi.dp(16), 0, HistoryUi.dp(16), 0);
        button.setBackground(HistoryUi.ripple(primary));
        button.setFocusable(true);
        button.setOnClickListener(v -> work.run());
        return button;
    }

    static void confirm(Context c, String title, String message, String action, Runnable work) {
        NativeSheet sheet = new NativeSheet(c, title);
        sheet.message(message);
        sheet.action("morphe_cancel", sheet.dialog::dismiss, false);
        sheet.action(
                action,
                () -> {
                    sheet.dialog.dismiss();
                    work.run();
                },
                true);
        sheet.show();
    }
}
