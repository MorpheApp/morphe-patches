/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import android.app.Activity;
import android.app.Dialog;
import android.widget.Toolbar;

import java.util.List;
import java.util.Set;

import app.morphe.extension.shared.settings.search.BaseSearchViewController;

public interface SettingsAssistantHost {
    Activity getActivity();

    BaseSearchViewController getSearchController();

    String getAppName();

    String getGitHubAppValue();

    int getTextColor();

    int getSecondaryTextColor();

    int getAccentColor();

    int getBackgroundColor();

    Toolbar createToolbar(Dialog dialog, String title, Runnable onBack);

    void styleDialog(Dialog dialog);

    Set<String> getLookScreenKeys();

    List<String> getExtraAppWords();

    List<String> getExtraStopWords();

    String getInputHint();

    String getOffTopicNote();
}
