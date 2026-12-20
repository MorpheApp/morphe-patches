/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6744
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import static app.morphe.extension.reddit.patches.HideNavigationButtonsPatch.TAB_HOME;
import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.os.Bundle;

import androidx.annotation.Nullable;

import java.util.Map;

import app.morphe.extension.reddit.patches.ChangeStartPagePatch;
import app.morphe.extension.reddit.patches.CustomFeedShortcut;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;

@SuppressWarnings("deprecation")
public final class StartPagePreference extends CustomDialogListPreference {
    public StartPagePreference(Context context) {
        super(context);
        setKey(Settings.CHANGE_START_PAGE.key);
        setTitle(str(getKey() + "_title"));
        setOnPreferenceChangeListener((preference, value) -> {
            if (!ChangeStartPagePatch.CUSTOM_FEED.equals(value)) {
                Settings.CHANGE_START_PAGE_LISTED_FEED.resetToDefault();
                Settings.CHANGE_START_PAGE_UNAVAILABLE_FEED.resetToDefault();
                return true;
            }
            // Save the path only after a selection. Cancel keeps the previous start page.
            NavigationBarCustomFeedDialog.show(context, CustomFeedShortcut.normalizePath(super.getValue()),
                    (path, name) -> {
                        // Without the Custom feed button, the feed list is only kept for the current session.
                        Settings.CHANGE_START_PAGE_LISTED_FEED.save(CustomFeedShortcut.isKnownFeed(path) ? path : "");
                        Settings.CHANGE_START_PAGE_UNAVAILABLE_FEED.resetToDefault();
                        setValue(path);
                        updateFromSetting();
                    });
            return false;
        });
    }

    @Override
    public boolean tracksNewEntries() {
        return false;
    }

    @Override
    public void updateFromSetting() {
        Map<String, String> pages = ChangeStartPagePatch.getStartPages(getContext());
        setEntries(pages.values().toArray(new CharSequence[0]));
        setEntryValues(pages.keySet().toArray(new CharSequence[0]));
        super.updateFromSetting();
    }

    @Nullable
    @Override
    public CharSequence getSummary() {
        // ListPreference formats the summary, but a feed name can contain a literal percent sign.
        if (ChangeStartPagePatch.CUSTOM_FEED.equals(getValue())) {
            String path = CustomFeedShortcut.normalizePath(super.getValue());
            for (CustomFeedShortcut.FeedEntry feed : CustomFeedShortcut.getKnownFeeds()) {
                if (path.equalsIgnoreCase(feed.path)) {
                    return feed.displayName;
                }
            }
            return CustomFeedShortcut.formatShortPath(path);
        }
        final int index = findIndexOfValue(getValue());
        return index < 0 ? null : getEntries()[index];
    }

    @Override
    public String getValue() {
        String value = super.getValue();
        if (ChangeStartPagePatch.isUnavailableFeed(value)) {
            return TAB_HOME;
        }
        if (CustomFeedShortcut.normalizePath(value) != null) {
            return ChangeStartPagePatch.CUSTOM_FEED;
        }
        return findIndexOfValue(value) < 0 ? TAB_HOME : value;
    }

    @Override
    protected void showDialog(@Nullable Bundle state) {
        updateFromSetting();
        super.showDialog(state);
    }
}
