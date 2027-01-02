/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.assistant;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.DialogFragment;
import android.app.Fragment;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.preference.Preference;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import app.morphe.extension.assistant.AiSearchTypePreference;
import app.morphe.extension.assistant.BuiltInSetting;
import app.morphe.extension.assistant.SettingsAssistant;
import app.morphe.extension.assistant.SettingsAssistantHost;
import app.morphe.extension.reddit.settings.RedditActivityHook;
import app.morphe.extension.reddit.settings.preference.RedditSettingsStyle;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.SharedSettings;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.settings.search.BaseSearchViewController;

@SuppressWarnings("deprecation")
public final class RedditSettingsAssistantHost implements SettingsAssistantHost {
    private static final String APP_NAME = "Reddit";

    private static final Set<String> LOOK_SCREEN_KEYS = Set.of(
            "morphe_general_screen",
            "morphe_appearance_theme_screen",
            "morphe_appearance_shapes_screen",
            "morphe_appearance_post_cards_screen",
            "morphe_appearance_tabs_screen",
            "morphe_navigation_bar_screen"
    );

    /**
     * Injection point.
     */
    @SuppressWarnings("unused")
    public static void onMainActivityCreated(Activity activity) {
        // Reddit does not restart after the first launch, so the download can start right away.
        SettingsAssistant.onMainActivityCreated(activity, false);
    }

    /**
     * Adds the assistant to the search bar of the settings.
     */
    public static void attach(BaseSearchViewController controller) {
        controller.setSearchAssistant(SettingsAssistant.createSearchAssistant(
                new RedditSettingsAssistantHost()));
    }

    public static Preference createTypePreference(Context context) {
        return new AiSearchTypePreference(context, SharedSettings.SETTINGS_AI_SEARCH_TYPE);
    }

    public static void closeAssistant() {
        SettingsAssistant.closeModel();
    }

    /**
     * @return If AI search is on, so the search bar of the Reddit settings shows the AI badge.
     */
    public static boolean isAiSearchOn() {
        return SettingsAssistant.isEnabled();
    }

    /**
     * @return If the user closed the AI search guide, so the search bars do not animate.
     */
    public static boolean isGuideDismissed() {
        return SettingsAssistant.isGuideDismissed();
    }

    @Nullable
    @Override
    public Activity getActivity() {
        BaseSearchViewController controller = getSearchController();
        if (controller != null) {
            return controller.getFragment().getActivity();
        }
        return RedditActivityHook.getFrontActivity();
    }

    @Nullable
    @Override
    public BaseSearchViewController getSearchController() {
        return RedditActivityHook.MorpheSettingsDialog.getCurrentSearchViewController();
    }

    @Override
    public String getAppName() {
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

    @Override
    public List<BuiltInSetting> getBuiltInSettings() {
        return RedditBuiltInSettings.get(RedditSettingsAssistantHost::openBuiltIn);
    }

    private static void openBuiltIn(String target) {
        Activity fallbackActivity = RedditActivityHook.getFrontActivity();
        BaseSearchViewController controller =
                RedditActivityHook.MorpheSettingsDialog.getCurrentSearchViewController();
        if (controller != null && controller.getFragment() instanceof Fragment fragment) {
            Activity hostActivity = fragment.getActivity();
            if (hostActivity != null
                    && AbstractPreferenceFragment.showRestartDialogIfNeeded(hostActivity)) {
                return;
            }
            Fragment parent = fragment.getParentFragment();
            if (parent instanceof DialogFragment dialog) {
                dialog.dismissAllowingStateLoss();
            } else if (hostActivity != null) {
                hostActivity.finish();
            }
        }
        Activity activity = RedditActivityHook.getFrontActivity();
        if (activity == null) {
            activity = fallbackActivity;
        }
        if (activity == null) {
            return;
        }
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(target));
            intent.setPackage(activity.getPackageName());
            activity.startActivity(intent);
        } catch (Exception ex) {
            Logger.printDebug(() -> "openBuiltIn failure", ex);
        }
    }
}
