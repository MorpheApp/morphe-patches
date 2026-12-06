/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import android.app.Activity;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.List;
import java.util.Set;

import app.morphe.extension.shared.settings.search.BaseSearchViewController;

/**
 * What the settings assistant needs to know about the app whose settings it searches.
 */
public interface SettingsAssistantHost {
    @Nullable
    Activity getActivity();

    @Nullable
    BaseSearchViewController getSearchController();

    String getAppName();

    int getTextColor();

    int getSecondaryTextColor();

    int getAccentColor();

    Set<String> getLookScreenKeys();

    List<String> getExtraAppWords();

    List<String> getExtraStopWords();

    /**
     * @return Examples of what to type, shown in the guide under the search bar.
     */
    String getInputHint();

    String getOffTopicNote();

    default List<BuiltInSetting> getBuiltInSettings() {
        return Collections.emptyList();
    }
}
