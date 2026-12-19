/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Insets;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.preference.Preference;
import android.preference.PreferenceGroup;
import android.preference.PreferenceScreen;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.TextView;
import android.widget.Toolbar;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.BaseAppRefreshRatePatch;
import app.morphe.extension.shared.patches.CustomFontPatch;
import app.morphe.extension.shared.patches.GmsCoreSupportPatch;
import app.morphe.extension.shared.settings.BaseActivityHook;
import app.morphe.extension.shared.settings.SharedSettings;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.settings.search.BaseSearchViewController;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.LanguageDirection;

@SuppressWarnings({"deprecation", "RedundantSuppression"})
public class ToolbarPreferenceFragment extends AbstractPreferenceFragment {

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == CustomFontFilePreference.PICK_FONT_REQUEST_CODE && CustomFontPatch.isPatchIncluded()) {
            CustomFontFilePreference.handleActivityResult(getContext(), resultCode, data);
        }
    }

    /**
     * Sorts the main settings screen, sets the toolbar of its screens, removes the settings
     * this install cannot use and marks the new settings.
     */
    protected void initializeMainScreen(PreferenceScreen screen) {
        sortPreferenceGroups(screen);
        setPreferenceScreenToolbar(screen);

        // Clunky work around until preferences are custom classes that manage themselves.
        // A mount (root) install has its branding applied while patching and cannot change
        // it at runtime. But the preferences must be added during patching because of
        // difficulties detecting during patching if it's a root installation. So instead
        // the non-functional preferences are removed during runtime.
        if (GmsCoreSupportPatch.isPackageNameOriginal()) {
            removePreferences(
                    SharedYouTubeSettings.CUSTOM_BRANDING_ICON.key,
                    SharedYouTubeSettings.CUSTOM_BRANDING_NOTIFICATION_ICON.key,
                    SharedYouTubeSettings.CUSTOM_BRANDING_NAME.key);
        }

        // The search bar of the main screen has an About button instead.
        if (SharedSettings.SETTINGS_SEARCH_BAR.get()) {
            removePreferences("morphe_about");
        }

        NewSettingsIndicator.markNewPreferences(screen);
    }

    /**
     * Removes the list of preferences from this fragment, if they exist.
     * @param keys Preference keys.
     */
    protected void removePreferences(String ... keys) {
        for (String key : keys) {
            Preference pref = findPreference(key);
            if (pref != null) {
                PreferenceGroup parent = pref.getParent();
                if (parent != null) {
                    Logger.printDebug(() -> "Removing preference: " + key);
                    parent.removePreference(pref);
                }
            }
        }
    }

    /**
     * Sets toolbar for all nested preference screens.
     */
    protected void setPreferenceScreenToolbar(PreferenceGroup parentGroup) {
        for (int i = 0, count = parentGroup.getPreferenceCount(); i < count; i++) {
            Preference childPreference = parentGroup.getPreference(i);
            setPreferenceIconColor(childPreference);

            if (childPreference instanceof PreferenceScreen) {
                ScreenInfoCategory screenInfo = removeScreenInfo((PreferenceScreen) childPreference);

                // Recursively set sub preferences.
                setPreferenceScreenToolbar((PreferenceScreen) childPreference);

                childPreference.setOnPreferenceClickListener(
                        childScreen -> {
                            Dialog preferenceScreenDialog = ((PreferenceScreen) childScreen).getDialog();
                            ViewGroup rootView = (ViewGroup) preferenceScreenDialog
                                    .findViewById(android.R.id.content)
                                    .getParent();

                            // Allow package-specific background customization.
                            customizeDialogBackground(rootView);
                            LanguageDirection.apply(rootView);

                            // Fix the system navigation bar color for submenus.
                            setNavigationBarColor(preferenceScreenDialog.getWindow());

                            // Set the refresh rate for submenus.
                            BaseAppRefreshRatePatch.setWindowRefreshRate(
                                    childScreen.getContext(),
                                    preferenceScreenDialog.getWindow()
                            );

                            // Fix edge-to-edge screen with Android 15 and YT 19.45+
                            // https://developer.android.com/develop/ui/views/layout/edge-to-edge#system-bars-insets
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                rootView.setOnApplyWindowInsetsListener((v, insets) -> {
                                    Insets statusInsets = insets.getInsets(WindowInsets.Type.statusBars());
                                    Insets navInsets = insets.getInsets(WindowInsets.Type.navigationBars());
                                    Insets cutoutInsets = insets.getInsets(WindowInsets.Type.displayCutout());

                                    // Apply padding for display cutout in landscape,
                                    // and in portrait if the status bar is hidden.
                                    int leftPadding = cutoutInsets.left;
                                    int rightPadding = cutoutInsets.right;
                                    int topPadding = Math.max(statusInsets.top, cutoutInsets.top);
                                    int bottomPadding = navInsets.bottom;

                                    v.setPadding(leftPadding, topPadding, rightPadding, bottomPadding);
                                    return insets;
                                });
                            }

                            Toolbar toolbar = new Toolbar(childScreen.getContext());
                            // The title can have a new setting dot, which is not shown here.
                            toolbar.setTitle(childScreen.getTitle().toString());
                            toolbar.setNavigationIcon(getBackButtonDrawable());
                            toolbar.setNavigationContentDescription(str("morphe_settings_navigate_up"));
                            toolbar.setNavigationOnClickListener(view -> preferenceScreenDialog.dismiss());

                            toolbar.setTitleMargin(Dim.dp16, 0, Dim.dp16, 0);

                            TextView toolbarTextView = Utils.getChildView(toolbar,
                                    true, TextView.class::isInstance);
                            if (toolbarTextView != null) {
                                applyToolbarTitleStyle(toolbarTextView);
                            }

                            if (screenInfo != null) {
                                ToolbarButtons.addToolbarButton(toolbar,
                                        ToolbarButtons.APP_INFO_ICON, ToolbarButtons.APP_INFO_ICON_BOLD,
                                        str("morphe_settings_screen_info_title"),
                                        () -> screenInfo.showDialog(toolbar.getContext(), childScreen.getTitle().toString()));
                            }

                            // Allow package-specific toolbar customization.
                            customizeToolbar(toolbar);

                            // Allow package-specific post-toolbar setup.
                            onPostToolbarSetup(toolbar, preferenceScreenDialog);

                            rootView.addView(BaseSearchViewController.wrapToolbarWithSearchBar(toolbar), 0);
                            Activity activity = getActivity();
                            BaseSearchViewController searchController = activity == null
                                    ? null
                                    : createSubPageSearchController(activity, toolbar, (PreferenceScreen) childScreen);
                            if (searchController != null) {
                                searchController.initializeSearchData();
                            }
                            return false;
                        }
                );
            } else if (childPreference instanceof PreferenceGroup childGroup) {
                // Screens can be inside a category, such as the sections of the main screen.
                setPreferenceScreenToolbar(childGroup);
            }
        }
    }

    @Nullable
    private static ScreenInfoCategory removeScreenInfo(PreferenceScreen screen) {
        for (int i = 0, count = screen.getPreferenceCount(); i < count; i++) {
            Preference preference = screen.getPreference(i);
            if (preference instanceof ScreenInfoCategory) {
                // Removed before search collects the preferences, the text is only for the dialog.
                screen.removePreference(preference);
                return (ScreenInfoCategory) preference;
            }
        }
        return null;
    }

    /**
     * Styles the title of a settings toolbar like the title of the app settings toolbar.
     */
    public static void applyToolbarTitleStyle(TextView title) {
        title.setTextColor(ThemeUtils.getAppForegroundColor());
        title.setTextSize(20);
        TitledPreferenceCategory.applyAppTitleStyle(title);
    }

    /**
     * Sets the system navigation bar color for the activity.
     * Applies the background color obtained from {@link ThemeUtils#getAppBackgroundColor()} to the navigation bar.
     * For Android 10 (API 29) and above, enforces navigation bar contrast to ensure visibility.
     */
    public static void setNavigationBarColor(@Nullable Window window) {
        if (window == null) {
            Logger.printDebug(() -> "Cannot set navigation bar color, window is null");
            return;
        }

        window.setNavigationBarColor(ThemeUtils.getAppBackgroundColor());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.setNavigationBarContrastEnforced(true);
        }
    }

    /**
     * Colors the icon of a preference, which is drawn with the text color of the platform and
     * not with the color the app uses for its foreground.
     */
    private static void setPreferenceIconColor(Preference preference) {
        Drawable icon = preference.getIcon();
        if (icon == null) {
            return;
        }

        // Mutate, otherwise every user of the same drawable is colored as well.
        Drawable mutated = icon.mutate();
        mutated.setTint(ThemeUtils.getAppForegroundColor());
        preference.setIcon(mutated);
    }

    /**
     * Returns the drawable for the back button.
     */
    @SuppressLint("UseCompatLoadingForDrawables")
    public static Drawable getBackButtonDrawable() {
        Drawable drawable = ResourceUtils.getDrawableOrThrow(
                Utils.appIsUsingBoldIcons()
                        ? "morphe_settings_toolbar_arrow_left_bold"
                        : "morphe_settings_toolbar_arrow_left");
        drawable.setTint(ThemeUtils.getAppForegroundColor());
        return drawable;
    }

    /**
     * Allows subclasses to customize the dialog's root view background.
     */
    protected void customizeDialogBackground(ViewGroup rootView) {
        rootView.setBackgroundColor(ThemeUtils.getAppBackgroundColor());
    }

    /**
     * Allows subclasses to customize the toolbar.
     */
    protected void customizeToolbar(Toolbar toolbar) {
        BaseActivityHook.setToolbarLayoutParams(toolbar);
    }

    /**
     * Allows subclasses to perform actions after toolbar setup.
     */
    protected void onPostToolbarSetup(Toolbar toolbar, Dialog preferenceScreenDialog) {}

    /**
     * @return The search controller of a sub-page, or null if the settings have no search.
     */
    @Nullable
    protected BaseSearchViewController createSubPageSearchController(
            Activity activity, Toolbar toolbar, PreferenceScreen subPage) {
        return null;
    }
}
