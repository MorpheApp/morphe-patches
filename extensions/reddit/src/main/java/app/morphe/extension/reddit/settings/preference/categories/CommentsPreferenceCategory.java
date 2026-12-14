/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference.categories;

import android.content.Context;
import android.preference.PreferenceScreen;

import app.morphe.extension.reddit.patches.AutoModeratorCommentsPatch;
import app.morphe.extension.reddit.patches.CollapseAllCommentsPatch;
import app.morphe.extension.reddit.patches.ColorizeCommentIndentLinesPatch;
import app.morphe.extension.reddit.patches.CommentEmojiReplyPatch;
import app.morphe.extension.reddit.patches.HideCommentFlairsAndBadgesPatch;
import app.morphe.extension.reddit.patches.RememberCollapsedCommentsPatch;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.settings.preference.BooleanSettingPreference;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;

@SuppressWarnings("deprecation")
public class CommentsPreferenceCategory extends ConditionalPreferenceCategory {
    public CommentsPreferenceCategory(Context context, PreferenceScreen screen) {
        super(context, screen, "morphe_comments_screen",
                "morphe_comments_screen_title", "morphe_comments_screen_summary");
    }

    @Override
    public boolean getSettingsStatus() {
        return AutoModeratorCommentsPatch.isPatchIncluded() ||
                HideCommentFlairsAndBadgesPatch.isPatchIncluded() ||
                CollapseAllCommentsPatch.isPatchIncluded() ||
                CommentEmojiReplyPatch.isPatchIncluded() ||
                ColorizeCommentIndentLinesPatch.isPatchIncluded() ||
                RememberCollapsedCommentsPatch.isPatchIncluded();
    }

    @Override
    public void addPreferences(Context context) {
        if (AutoModeratorCommentsPatch.isPatchIncluded()) {
            addPreference(new CustomDialogListPreference(
                    context,
                    Settings.AUTOMODERATOR_COMMENTS
            ));
        }

        if (HideCommentFlairsAndBadgesPatch.isPatchIncluded()) {
            addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_COMMENT_AVATARS
            ));
            addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_COMMENT_USER_FLAIRS
            ));
            addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_COMMENT_COMMUNITY_BADGES
            ));
        }

        if (CollapseAllCommentsPatch.isPatchIncluded()) {
            addPreference(new BooleanSettingPreference(
                    context,
                    Settings.COLLAPSE_ALL_COMMENTS
            ));
            addIndentedPreference(this, new CustomDialogListPreference(
                    context,
                    Settings.COLLAPSE_ALL_COMMENTS_SCOPE
            ));
        }

        if (CommentEmojiReplyPatch.isPatchIncluded()) {
            addPreference(new BooleanSettingPreference(
                    context,
                    Settings.COMMENT_EMOJI_REPLY
            ));
        }

        if (ColorizeCommentIndentLinesPatch.isPatchIncluded()) {
            addPreference(new BooleanSettingPreference(
                    context,
                    Settings.COLORIZE_COMMENT_INDENT_LINES
            ));
            addIndentedPreference(this, new CustomDialogListPreference(
                    context,
                    Settings.COLORIZE_COMMENT_INDENT_LINES_PALETTE
            ));
        }

        if (RememberCollapsedCommentsPatch.isPatchIncluded()) {
            addPreference(new BooleanSettingPreference(
                    context,
                    Settings.REMEMBER_COLLAPSED_COMMENTS
            ));
        }
    }
}
