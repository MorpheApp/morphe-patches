/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.os.Bundle;
import android.util.TypedValue;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.morphe.extension.shared.theme.ThemeUtils;

/**
 * Host for apps whose Morphe settings are a preference fragment in their own activity,
 * such as YouTube and YouTube Music. The model is closed when that activity is destroyed.
 */
public abstract class ActivitySettingsAssistantHost implements SettingsAssistantHost {
    @Nullable
    private final Activity activity;

    protected ActivitySettingsAssistantHost(Context context) {
        activity = context instanceof Activity a ? a : null;
        if (activity != null) {
            closeModelOnDestroy(activity);
        }
    }

    private static void closeModelOnDestroy(Activity targetActivity) {
        Application app = targetActivity.getApplication();
        if (app == null) {
            return;
        }
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityCreated(@NonNull Activity a, @Nullable Bundle savedInstanceState) {
            }

            @Override
            public void onActivityStarted(@NonNull Activity a) {
            }

            @Override
            public void onActivityResumed(@NonNull Activity a) {
            }

            @Override
            public void onActivityPaused(@NonNull Activity a) {
            }

            @Override
            public void onActivityStopped(@NonNull Activity a) {
            }

            @Override
            public void onActivitySaveInstanceState(@NonNull Activity a, @NonNull Bundle outState) {
            }

            @Override
            public void onActivityDestroyed(@NonNull Activity a) {
                if (a == targetActivity) {
                    app.unregisterActivityLifecycleCallbacks(this);
                    SettingsAssistant.closeModel();
                }
            }
        });
    }

    @Nullable
    @Override
    public Activity getActivity() {
        return activity;
    }

    @Override
    public int getTextColor() {
        return ThemeUtils.getAppForegroundColor();
    }

    @Override
    public int getSecondaryTextColor() {
        return resolveThemeColor(android.R.attr.textColorSecondary);
    }

    @Override
    public int getAccentColor() {
        return resolveThemeColor(android.R.attr.colorAccent);
    }

    @Override
    public String getInputHint() {
        return str("morphe_settings_assistant_hint");
    }

    @Override
    public String getOffTopicNote() {
        return str("morphe_settings_assistant_offtopic_note");
    }

    /**
     * @return The theme color of the attribute, or the text color if the theme has none.
     */
    private int resolveThemeColor(int attr) {
        if (activity == null) {
            return getTextColor();
        }
        TypedValue typedValue = new TypedValue();
        if (activity.getTheme().resolveAttribute(attr, typedValue, true)) {
            if (typedValue.resourceId != 0) {
                // Also resolves plain color resources.
                return activity.getColorStateList(typedValue.resourceId).getDefaultColor();
            }
            if (typedValue.type >= TypedValue.TYPE_FIRST_COLOR_INT
                    && typedValue.type <= TypedValue.TYPE_LAST_COLOR_INT) {
                return typedValue.data;
            }
        }
        return getTextColor();
    }
}
