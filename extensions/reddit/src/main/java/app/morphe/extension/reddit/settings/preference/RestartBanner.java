/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7456
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.Color;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;

import app.morphe.extension.reddit.patches.ThemePatch;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * Banner shown when applied changes need an app restart to take effect.
 */
final class RestartBanner extends LinearLayout {

    private static final int BANNER_ALPHA = Math.round(0.12f * 255);

    private static final View.AccessibilityDelegate BUTTON_DELEGATE = new View.AccessibilityDelegate() {
        @Override
        public void onInitializeAccessibilityNodeInfo(@NonNull View host, @NonNull AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(host, info);
            info.setClassName(Button.class.getName());
        }
    };

    private final TextView messageView;
    private final TextView applyButton;

    RestartBanner(Context context, String text) {
        super(context);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setPadding(Dim.dp12, Dim.dp12, Dim.dp12, Dim.dp12);
        setVisibility(View.GONE);

        messageView = new TextView(context);
        messageView.setText(text);
        messageView.setTextSize(14);
        messageView.setMaxLines(2);
        messageView.setEllipsize(TextUtils.TruncateAt.END);
        LayoutParams textParams = new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textParams.setMarginEnd(Dim.dp12);
        addView(messageView, textParams);

        applyButton = new TextView(context);
        applyButton.setText(str("morphe_theme_apply"));
        applyButton.setTextSize(14);
        applyButton.setTypeface(ThemePreviewPreference.MEDIUM_TYPEFACE);
        applyButton.setMinimumHeight(Dim.dp36);
        applyButton.setGravity(Gravity.CENTER);
        applyButton.setPaddingRelative(Dim.dp(14), 0, Dim.dp(14), 0);
        applyButton.setSingleLine(true);
        applyButton.setEllipsize(TextUtils.TruncateAt.END);
        applyButton.setClickable(true);
        applyButton.setFocusable(true);
        applyButton.setAccessibilityDelegate(BUTTON_DELEGATE);
        applyButton.setOnClickListener(v -> {
            try {
                Utils.restartApp(context);
            } catch (Exception ex) {
                Logger.printException(() -> "restartApp failure", ex);
            }
        });
        addView(applyButton, new LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    void update(boolean pending, @ColorInt int textColor) {
        setVisibility(pending ? View.VISIBLE : View.GONE);
        if (!pending) {
            return;
        }
        int accent = ThemePatch.getPreviewColors(Utils.isDarkModeEnabled(), false).accentButton();
        int settingsBg = RedditSettingsStyle.getSettingsBackgroundColor() | 0xFF000000;
        int bannerBg = ColorUtils.compositeColors(
                ColorUtils.setAlphaComponent(accent, BANNER_ALPHA), settingsBg);
        setBackground(CustomDialog.createRoundedBackground(12, bannerBg));
        messageView.setTextColor(textColor);
        applyButton.setBackground(CustomDialog.createRoundedBackground(18, accent));
        double whiteContrast = ColorUtils.calculateContrast(Color.WHITE, accent);
        double blackContrast = ColorUtils.calculateContrast(Color.BLACK, accent);
        applyButton.setTextColor(whiteContrast >= blackContrast ? Color.WHITE : Color.BLACK);
    }
}
