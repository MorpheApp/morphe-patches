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
import android.app.Dialog;
import android.content.Context;
import android.graphics.Insets;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.TextView;
import android.widget.Toolbar;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.BaseAppRefreshRatePatch;
import app.morphe.extension.shared.settings.BaseActivityHook;
import app.morphe.extension.shared.settings.preference.ToolbarPreferenceFragment;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;

/**
 * Host for apps whose Morphe settings are a {@link ToolbarPreferenceFragment} in their own
 * activity, such as YouTube and YouTube Music. The model is closed when that activity is destroyed.
 */
public abstract class ToolbarSettingsAssistantHost implements SettingsAssistantHost {
    private static final float TOOLBAR_TITLE_SIZE_SP = 20;

    @Nullable
    private final Activity activity;

    protected ToolbarSettingsAssistantHost(Context context) {
        activity = context instanceof Activity a ? a : null;
        if (activity != null) {
            closeModelOnDestroy(activity);
        }
    }

    /**
     * @return The back arrow of the app's settings toolbar.
     */
    protected abstract Drawable getBackButtonDrawable();

    private static void closeModelOnDestroy(Activity targetActivity) {
        Application app = targetActivity.getApplication();
        if (app == null) {
            return;
        }
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityCreated(Activity a, @Nullable Bundle savedInstanceState) {
            }

            @Override
            public void onActivityStarted(Activity a) {
            }

            @Override
            public void onActivityResumed(Activity a) {
            }

            @Override
            public void onActivityPaused(Activity a) {
            }

            @Override
            public void onActivityStopped(Activity a) {
            }

            @Override
            public void onActivitySaveInstanceState(Activity a, Bundle outState) {
            }

            @Override
            public void onActivityDestroyed(Activity a) {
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
    public int getBackgroundColor() {
        return ThemeUtils.getAppBackgroundColor();
    }

    @Override
    @SuppressWarnings("deprecation")
    public Toolbar createToolbar(Dialog dialog, String title, Runnable onBack) {
        Toolbar toolbar = new Toolbar(dialog.getContext());
        toolbar.setTitle(title);
        toolbar.setNavigationIcon(getBackButtonDrawable());
        toolbar.setNavigationContentDescription(str("morphe_settings_navigate_up"));
        toolbar.setNavigationOnClickListener(view -> onBack.run());
        toolbar.setTitleMargin(Dim.dp16, 0, Dim.dp16, 0);

        TextView toolbarTextView = Utils.getChildView(toolbar, true, TextView.class::isInstance);
        if (toolbarTextView != null) {
            toolbarTextView.setTextColor(ThemeUtils.getAppForegroundColor());
            toolbarTextView.setTextSize(TOOLBAR_TITLE_SIZE_SP);
        }

        BaseActivityHook.setToolbarLayoutParams(toolbar);
        return toolbar;
    }

    @Override
    public void styleDialog(Dialog dialog) {
        Window window = dialog.getWindow();
        if (window != null) {
            ToolbarPreferenceFragment.setNavigationBarColor(window);
            BaseAppRefreshRatePatch.setWindowRefreshRate(dialog.getContext(), window);
        }

        View contentView = dialog.findViewById(android.R.id.content);
        if (contentView != null && contentView.getParent() instanceof ViewGroup rootView) {
            rootView.setBackgroundColor(getBackgroundColor());
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                rootView.setOnApplyWindowInsetsListener((v, insets) -> {
                    Insets statusInsets = insets.getInsets(WindowInsets.Type.statusBars());
                    Insets navInsets = insets.getInsets(WindowInsets.Type.navigationBars());
                    Insets cutoutInsets = insets.getInsets(WindowInsets.Type.displayCutout());

                    v.setPadding(
                            cutoutInsets.left,
                            Math.max(statusInsets.top, cutoutInsets.top),
                            cutoutInsets.right,
                            navInsets.bottom
                    );
                    // Consume so root's fitsSystemWindows doesn't apply the top inset a second time.
                    return WindowInsets.CONSUMED;
                });
            }
        }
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
