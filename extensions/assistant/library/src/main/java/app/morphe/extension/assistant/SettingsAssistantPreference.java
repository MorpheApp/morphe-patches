/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;

@SuppressWarnings({"deprecation", "unused"})
public abstract class SettingsAssistantPreference extends Preference {
    public static final String KEY = "morphe_settings_assistant";

    private SettingsAssistantHost host;
    private TextView summaryView;

    public SettingsAssistantPreference(Context context) {
        super(context);
        init();
    }

    public SettingsAssistantPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        setKey(KEY);
        setPersistent(false);
        setSelectable(true);
    }

    protected abstract SettingsAssistantHost createHost();

    private SettingsAssistantHost getHost() {
        if (host == null) {
            host = createHost();
        }
        return host;
    }

    @SuppressLint("MissingSuperCall")
    @Override
    protected View onCreateView(ViewGroup parent) {
        Context context = getContext();
        SettingsAssistantHost currentHost = getHost();

        LinearLayout wrapper = new LinearLayout(context);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        wrapper.setPadding(Dim.dp16, Dim.dp8, Dim.dp16, Dim.dp8);

        LinearLayout card = new LinearLayout(context);
        card.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPaddingRelative(Dim.dp16, Dim.dp(14), Dim.dp16, Dim.dp(14));
        card.setClickable(true);
        card.setFocusable(true);
        card.setBackground(SettingsAssistant.buildTintedBackground(
                context, currentHost, 16f, true, 26));
        int rippleResId = ThemeUtils.getThemeResourceId(
                context, android.R.attr.selectableItemBackground);
        if (rippleResId != 0) {
            card.setForeground(context.getDrawable(rippleResId));
            card.setClipToOutline(true);
        }

        int iconSize = Dim.dp24;
        ImageView sparkle = new ImageView(context);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(iconSize, iconSize);
        iconParams.setMarginEnd(Dim.dp(14));
        sparkle.setLayoutParams(iconParams);
        sparkle.setScaleType(ImageView.ScaleType.FIT_CENTER);
        sparkle.setImageDrawable(new SparkleDrawable());
        card.addView(sparkle);

        LinearLayout textContainer = new LinearLayout(context);
        textContainer.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        textContainer.setOrientation(LinearLayout.VERTICAL);

        TextView titleView = new TextView(context);
        titleView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        titleView.setText(str("morphe_settings_assistant_title"));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        if (currentHost.getTextColor() != 0) {
            titleView.setTextColor(currentHost.getTextColor());
        }
        textContainer.addView(titleView);

        summaryView = new TextView(context);
        LinearLayout.LayoutParams summaryParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        summaryParams.topMargin = Dim.dp2;
        summaryView.setLayoutParams(summaryParams);
        summaryView.setText(SettingsAssistant.getCardSummary());
        summaryView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        if (currentHost.getSecondaryTextColor() != 0) {
            summaryView.setTextColor(currentHost.getSecondaryTextColor());
        }
        textContainer.addView(summaryView);

        card.addView(textContainer);
        card.setOnClickListener(v -> openAssistant());
        wrapper.addView(card);
        return wrapper;
    }

    @Override
    protected void onBindView(View view) {
        super.onBindView(view);
        refreshSummary();
    }

    @Override
    protected void onClick() {
        openAssistant();
    }

    private void openAssistant() {
        SettingsAssistant.show(getHost(), this::refreshSummary);
    }

    private void refreshSummary() {
        if (summaryView != null) {
            summaryView.setText(SettingsAssistant.getCardSummary());
        }
    }
}
