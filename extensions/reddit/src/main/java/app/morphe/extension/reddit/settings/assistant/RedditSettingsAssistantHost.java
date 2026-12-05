/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.assistant;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.Dialog;
import android.view.Window;
import android.widget.Toolbar;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import app.morphe.extension.assistant.SettingsAssistant;
import app.morphe.extension.assistant.SettingsAssistantHost;
import app.morphe.extension.reddit.settings.RedditActivityHook;
import app.morphe.extension.reddit.settings.preference.RedditSettingsStyle;
import app.morphe.extension.shared.settings.search.BaseSearchViewController;

public final class RedditSettingsAssistantHost implements SettingsAssistantHost {
    private static final String APP_NAME = "Reddit";

    private static final Set<String> LOOK_SCREEN_KEYS = Set.of(
            "morphe_general_screen",
            "morphe_navigation_bar_screen",
            "morphe_glass_navigation_bar_screen"
    );

    public static void closeAssistant() {
        SettingsAssistant.closeModel();
    }

    @Override
    public Activity getActivity() {
        BaseSearchViewController controller = getSearchController();
        if (controller != null) {
            return controller.getFragment().getActivity();
        }
        return RedditActivityHook.getFrontActivity();
    }

    @Override
    public BaseSearchViewController getSearchController() {
        return RedditActivityHook.MorpheSettingsDialog.getCurrentSearchViewController();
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
        return RedditSettingsStyle.getTextColor();
    }

    @Override
    public int getSecondaryTextColor() {
        return RedditSettingsStyle.secondaryColor();
    }

    @Override
    public int getAccentColor() {
        return RedditSettingsStyle.headerColor();
    }

    @Override
    public int getBackgroundColor() {
        return RedditSettingsStyle.getSettingsBackgroundColor();
    }

    @Override
    public Toolbar createToolbar(Dialog dialog, String title, Runnable onBack) {
        Toolbar toolbar = RedditSettingsStyle.createToolbar(dialog.getContext(), title, onBack);
        RedditSettingsStyle.applyToolbarElevation(toolbar);
        return toolbar;
    }

    @Override
    public void styleDialog(Dialog dialog) {
        Window window = dialog.getWindow();
        if (window != null) {
            RedditSettingsStyle.styleWindow(window);
        }
    }

    @Override
    public Set<String> getLookScreenKeys() {
        return LOOK_SCREEN_KEYS;
    }

    @Override
    public List<String> getExtraAppWords() {
        return Collections.emptyList();
    }

    @Override
    public List<String> getExtraStopWords() {
        return Collections.emptyList();
    }

    @Override
    public String getInputHint() {
        return str("morphe_settings_assistant_hint");
    }

    @Override
    public String getOffTopicNote() {
        String noteFmt = str("morphe_settings_assistant_offtopic_note");
        return !noteFmt.isEmpty()
                ? String.format(Locale.getDefault(), noteFmt, APP_NAME)
                : "";
    }
}
