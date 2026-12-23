/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import android.app.Activity;

import java.util.List;
import java.util.Set;

import app.morphe.extension.assistant.AssistantCatalog.SettingEntry;
import app.morphe.extension.shared.settings.search.BaseSearchViewController;

/**
 * An app with one screen of settings that change how the app looks.
 */
final class FakeHost implements SettingsAssistantHost {

    static final String LOOK_SCREEN = "look_screen";

    static SettingEntry entry(String key, String title, String summary) {
        return entry(key, title, summary, "Feed", "feed_screen", "");
    }

    static SettingEntry entry(String key, String title, String summary, String pagePath, String screen,
                              String aiHint) {
        return new SettingEntry(null, key, title, summary, summary, screen, null, pagePath, Set.of(screen),
                null, "", "", null, aiHint);
    }

    static BuiltInSetting builtIn(String id, String title, String does, String... keywords) {
        return new BuiltInSetting(id, title, "Account > " + title, does, keywords, null);
    }

    @Override
    public Activity getActivity() {
        return null;
    }

    @Override
    public BaseSearchViewController getSearchController() {
        return null;
    }

    @Override
    public String getAppName() {
        return "Example";
    }

    @Override
    public int getTextColor() {
        return 0;
    }

    @Override
    public int getSecondaryTextColor() {
        return 0;
    }

    @Override
    public int getAccentColor() {
        return 0;
    }

    @Override
    public Set<String> getLookScreenKeys() {
        return Set.of(LOOK_SCREEN);
    }

    @Override
    public List<String> getExtraAppWords() {
        return List.of("Shorts");
    }

    @Override
    public List<String> getExtraStopWords() {
        return List.of("Example");
    }

    @Override
    public String getInputHint() {
        return "";
    }

    @Override
    public String getOffTopicNote() {
        return "";
    }
}
