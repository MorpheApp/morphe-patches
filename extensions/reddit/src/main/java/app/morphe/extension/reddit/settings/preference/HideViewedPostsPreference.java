/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6493
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.text.TextUtils;

import app.morphe.extension.reddit.patches.HideViewedPostsPatch;
import app.morphe.extension.reddit.patches.HideViewedPostsPatch.ViewedPosts;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;

/**
 * Shows the chosen entry above a description of the setting.
 * Turning the setting off also forgets the viewed posts.
 */
@SuppressWarnings("deprecation")
public final class HideViewedPostsPreference extends CustomDialogListPreference {

    public HideViewedPostsPreference(Context context) {
        super(context, Settings.HIDE_VIEWED_POSTS);
    }

    @Override
    public CharSequence getSummary() {
        return TextUtils.concat(super.getSummary(), "\n", str(getKey() + "_summary"));
    }

    /**
     * Also called if an import or a reset turned the setting off.
     */
    @Override
    public void updateFromSetting() {
        super.updateFromSetting();

        if (Settings.HIDE_VIEWED_POSTS.get() == ViewedPosts.OFF) {
            HideViewedPostsPatch.clearViewed();
        }
    }
}
