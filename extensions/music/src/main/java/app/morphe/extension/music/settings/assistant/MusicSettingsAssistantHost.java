/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.assistant;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.graphics.BlendMode;
import android.graphics.BlendModeColorFilter;
import android.graphics.Insets;
import android.graphics.PorterDuff;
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

import java.util.List;
import java.util.Set;

import app.morphe.extension.assistant.SettingsAssistant;
import app.morphe.extension.assistant.SettingsAssistantHost;
import app.morphe.extension.music.settings.MusicActivityHook;
import app.morphe.extension.music.settings.preference.MusicPreferenceFragment;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.BaseAppRefreshRatePatch;
import app.morphe.extension.shared.settings.BaseActivityHook;
import app.morphe.extension.shared.settings.preference.ToolbarPreferenceFragment;
import app.morphe.extension.shared.settings.search.BaseSearchViewController;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;

final class MusicSettingsAssistantHost implements SettingsAssistantHost {
    private static final String APP_NAME = "YouTube Music";

    private static final Set<String> LOOK_SCREEN_KEYS = Set.of(
            "morphe_general_screen",
            "morphe_appearance_screen",
            "morphe_navigation_screen",
            "morphe_feed_screen"
    );

    private static final List<String> EXTRA_APP_WORDS = List.of(
            "music", "song", "songs", "album", "artist", "playlist", "lyrics",
            "player", "playback", "quality", "video", "sponsor", "dislike",
            "scrobbling", "discord", "feed", "tab", "ads"
    );

    private static final List<String> EXTRA_STOP_WORDS = List.of("youtube", "music");

    private final Activity activity;
    private boolean lifecycleRegistered;

    MusicSettingsAssistantHost(Context context) {
        this.activity = context instanceof Activity a ? a : null;
        if (this.activity != null) {
            registerCloseListener(this.activity);
        }
    }

    private void registerCloseListener(Activity targetActivity) {
        if (lifecycleRegistered) {
            return;
        }
        Application app = targetActivity.getApplication();
        if (app == null) {
            return;
        }
        lifecycleRegistered = true;
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityCreated(Activity a, Bundle savedInstanceState) {}

            @Override
            public void onActivityStarted(Activity a) {}

            @Override
            public void onActivityResumed(Activity a) {}

            @Override
            public void onActivityPaused(Activity a) {}

            @Override
            public void onActivityStopped(Activity a) {}

            @Override
            public void onActivitySaveInstanceState(Activity a, Bundle outState) {}

            @Override
            public void onActivityDestroyed(Activity a) {
                if (a == targetActivity) {
                    app.unregisterActivityLifecycleCallbacks(this);
                    lifecycleRegistered = false;
                    SettingsAssistant.closeModel();
                }
            }
        });
    }

    @Override
    public Activity getActivity() {
        return activity;
    }

    @Override
    public BaseSearchViewController getSearchController() {
        return MusicActivityHook.searchViewController;
    }

    @Override
    public String getAppName() {
        return APP_NAME;
    }

    @Override
    public String getGitHubAppValue() {
        return APP_NAME;
    }

    @Override
    public int getTextColor() {
        return ThemeUtils.getAppForegroundColor();
    }

    @Override
    public int getSecondaryTextColor() {
        return activity != null
                ? resolveThemeColor(activity, android.R.attr.textColorSecondary, getTextColor())
                : getTextColor();
    }

    @Override
    public int getAccentColor() {
        return activity != null
                ? resolveThemeColor(activity, android.R.attr.colorAccent, getTextColor())
                : getTextColor();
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

        Drawable navigationIcon = MusicPreferenceFragment.getBackButtonDrawable();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            navigationIcon.setColorFilter(new BlendModeColorFilter(
                    ThemeUtils.getAppForegroundColor(), BlendMode.SRC_IN));
        } else {
            navigationIcon.setColorFilter(ThemeUtils.getAppForegroundColor(), PorterDuff.Mode.SRC_IN);
        }
        toolbar.setNavigationIcon(navigationIcon);

        toolbar.setNavigationContentDescription(str("morphe_settings_navigate_up"));
        toolbar.setNavigationOnClickListener(view -> onBack.run());
        toolbar.setTitleMargin(Dim.dp16, 0, Dim.dp16, 0);

        TextView toolbarTextView = Utils.getChildView(toolbar, true, TextView.class::isInstance);
        if (toolbarTextView != null) {
            toolbarTextView.setTextColor(ThemeUtils.getAppForegroundColor());
            toolbarTextView.setTextSize(20);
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
    public Set<String> getLookScreenKeys() {
        return LOOK_SCREEN_KEYS;
    }

    @Override
    public List<String> getExtraAppWords() {
        return EXTRA_APP_WORDS;
    }

    @Override
    public List<String> getExtraStopWords() {
        return EXTRA_STOP_WORDS;
    }

    @Override
    public String getInputHint() {
        return str("morphe_settings_assistant_hint");
    }

    @Override
    public String getOffTopicNote() {
        return str("morphe_settings_assistant_offtopic_note");
    }

    private static int resolveThemeColor(Context context, int attr, int fallback) {
        TypedValue typedValue = new TypedValue();
        if (context.getTheme().resolveAttribute(attr, typedValue, true)) {
            if (typedValue.resourceId != 0) {
                try {
                    return context.getColorStateList(typedValue.resourceId).getDefaultColor();
                } catch (Exception ignored) {
                    return context.getColor(typedValue.resourceId);
                }
            }
            if (typedValue.type >= TypedValue.TYPE_FIRST_COLOR_INT
                    && typedValue.type <= TypedValue.TYPE_LAST_COLOR_INT) {
                return typedValue.data;
            }
        }
        return fallback;
    }
}
