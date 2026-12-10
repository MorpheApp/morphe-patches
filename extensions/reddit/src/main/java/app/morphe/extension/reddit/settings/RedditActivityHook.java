/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.app.DialogFragment;
import android.app.FragmentManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toolbar;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

import app.morphe.extension.reddit.settings.assistant.RedditSettingsAssistantHost;
import app.morphe.extension.reddit.settings.preference.RedditPreferenceFragment;
import app.morphe.extension.reddit.settings.preference.RedditSettingsStyle;
import app.morphe.extension.reddit.settings.search.RedditSearchViewController;
import app.morphe.extension.reddit.ui.MorpheSettingsIconVectorDrawable;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.SettingsAssistantPatch;
import app.morphe.extension.shared.patches.SettingsNamePatch;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.settings.search.AiSearchBorderDrawable;
import app.morphe.extension.shared.settings.search.AiSearchIconDrawable;
import app.morphe.extension.shared.settings.search.BaseSearchViewController;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.LanguageDirection;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function1;
import kotlin.jvm.functions.Function2;

@SuppressWarnings({"deprecation", "unused"})
public class RedditActivityHook {
    private static final Drawable MORPHE_ICON = MorpheSettingsIconVectorDrawable.getIcon();
    private static final String MORPHE_LABEL = "Morphe";
    private static final String EXTRA_INITIAL_URL = "com.reddit.extra.initial_url";
    private static final String PRIVACY_POLICY_URI = Objects.requireNonNull(
            ResourceUtils.getString("privacy_policy_uri"));

    /**
     * Keys of the Compose settings rows. The privacy policy row is copied as the Morphe settings row.
     * 2026.30.0+
     */
    private static final String PRIVACY_POLICY_ROW_KEY = "key_pref_privacy_policy";
    private static final String MORPHE_SETTING_ROW_KEY = "key_pref_morphe";
    private static final String MORPHE_SETTINGS_DIALOG_TAG = "morphe_settings";
    private static final String MORPHE_SETTINGS_ICON_DRAWABLE = "morphe_settings_icon_reddit";
    private static final String ARG_OPEN_SEARCH = "open_search";

    /**
     * Draws the Morphe icon in the leading icon slot of the Compose settings row.
     */
    private static final Function2<Object, Object, Object> MORPHE_ICON_COMPOSABLE = new MorpheIconComposable();

    /**
     * Compose settings row of the app. The interface and its methods are added during patching.
     * 2026.30.0+
     */
    public interface ComposeSettingRow {
        String patch_getKey();

        /**
         * @return A copy of this row with another key.
         */
        Object patch_copyWithKey(String key);
    }

    /**
     * Injection point.
     * 2026.29.0 and older.
     */
    public static Drawable getSettingIcon() {
        return MORPHE_ICON;
    }

    /**
     * Injection point.
     */
    public static String getSettingLabel() {
        String customName = SettingsNamePatch.getCustomSettingsName();
        return customName != null ? customName : MORPHE_LABEL;
    }

    /**
     * Injection point.
     */
    public static Function0<Object> getGoogleSignInFunction() {
        // Must use anonymous declaration.
        // Using a lambda creates a different bytecode that doesn't work.
        // noinspection Convert2Lambda
        return new Function0<>() {
            @Override
            public Object invoke() {
                Utils.showToastLong(str("morphe_google_signin_not_available_toast"));
                return null;
            }
        };
    }

    /**
     * Injection point.
     */
    public static boolean hook(Activity activity) {
        if (isMorpheSettingsActivity(activity)) {
            initialize(activity);
            return true;
        }

        return false;
    }

    private static boolean isMorpheSettingsActivity(Activity activity) {
        return MORPHE_LABEL.equals(activity.getIntent().getStringExtra(EXTRA_INITIAL_URL));
    }

    /**
     * Injection point.
     * 2026.29.0 and older.
     * <p>
     * Overrides {@link Activity#finish()} of the settings activity.
     *
     * @return If the restart dialog is shown, and the original finish method must not run yet.
     */
    public static boolean handleFinish(Activity activity) {
        if (!isMorpheSettingsActivity(activity)) {
            return false;
        }

        return AbstractPreferenceFragment.showRestartDialogIfNeeded(activity);
    }

    /**
     * Injection point.
     */
    public static Intent initializeByIntent(Context context) {
        Intent intent = new Intent();
        intent.setClassName(context, "com.reddit.webembed.browser.WebBrowserActivity");
        intent.putExtra(EXTRA_INITIAL_URL, MORPHE_LABEL);
        return intent;
    }

    /**
     * Injection point.
     */
    public static void initialize(Activity activity) {
        int fragmentId = View.generateViewId();
        FrameLayout fragment = new FrameLayout(activity);
        fragment.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
        fragment.setId(fragmentId);

        LinearLayout linearLayout = new LinearLayout(activity);
        linearLayout.setLayoutParams(new LinearLayout.LayoutParams(-1, -1));
        linearLayout.setOrientation(LinearLayout.VERTICAL);
        linearLayout.setFitsSystemWindows(true);
        linearLayout.setTransitionGroup(true);
        linearLayout.addView(fragment);
        linearLayout.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        LanguageDirection.apply(linearLayout);
        activity.setContentView(linearLayout);

        activity.getFragmentManager()
                .beginTransaction()
                .replace(fragmentId, new RedditPreferenceFragment())
                .commit();
    }

    /**
     * Injection point.
     */
    public static boolean isAcknowledgment(Enum<?> e) {
        return e != null && "ACKNOWLEDGMENTS".equals(e.name());
    }

    /**
     * Injection point.
     * 2026.25.0 - 2026.29.0
     */
    public static boolean openMorpheSettings(Activity activity, Uri uri) {
        if (uri != null && PRIVACY_POLICY_URI.equals(uri.toString())) {
            showSettingsDialog(activity);
            return true;
        }
        return false;
    }

    /**
     * Injection point.
     * 2026.30.0+
     *
     * @param rows All Compose settings rows of the app.
     * @return The rows and the Morphe settings row, a copy of the privacy policy row.
     */
    public static Set<Object> addMorpheSettingRow(Set<Object> rows) {
        try {
            for (Object row : rows) {
                if (row instanceof ComposeSettingRow settingRow
                        && PRIVACY_POLICY_ROW_KEY.equals(settingRow.patch_getKey())) {
                    Set<Object> newRows = new LinkedHashSet<>(rows);
                    newRows.add(settingRow.patch_copyWithKey(MORPHE_SETTING_ROW_KEY));
                    return newRows;
                }
            }
            Logger.printException(() -> "Privacy policy settings row not found");
        } catch (Exception ex) {
            Logger.printException(() -> "addMorpheSettingRow failure", ex);
        }
        return rows;
    }

    /**
     * Modified during patching.
     *
     * @return If the privacy policy link of the app settings opens the Morphe settings,
     *         so the Morphe settings must show the privacy policy link instead.
     */
    public static boolean isPrivacyPolicyReplaced() {
        return false;
    }

    /**
     * Injection point.
     * 2026.30.0+
     *
     * @param key The key of a Compose settings row.
     * @return If the row is the Morphe settings row.
     */
    public static boolean isMorpheSettingRow(String key) {
        return MORPHE_SETTING_ROW_KEY.equals(key);
    }

    /**
     * Injection point.
     * 2026.30.0+
     *
     * @return The leading icon of the Morphe settings row.
     */
    public static Function2<Object, Object, Object> getSettingIconComposable() {
        return MORPHE_ICON_COMPOSABLE;
    }

    /**
     * Injection point.
     * 2026.30.0+
     *
     * @param original The original click handler of the row, which captures the Compose context.
     * @return A click handler that opens the Morphe settings.
     */
    public static Function0<Object> getSettingOnClick(Function0<?> original) {
        final Activity rowActivity = findActivity(original);

        // Must use anonymous declaration.
        // noinspection Convert2Lambda
        return new Function0<>() {
            @Override
            public Object invoke() {
                showSettingsDialog(activityOrFront(rowActivity));
                return null;
            }
        };
    }

    /**
     * @return The activity of a Context captured by a Kotlin lambda, or null if none is found.
     */
    private static Activity findActivity(Object lambda) {
        if (lambda == null) return null;
        try {
            for (Field field : lambda.getClass().getDeclaredFields()) {
                if (field.getType().isPrimitive()) continue;
                field.setAccessible(true);
                Activity activity = unwrapActivity(field.get(lambda));
                if (activity != null) {
                    return activity;
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "findActivity failure", ex);
        }
        return null;
    }

    /**
     * @return The activity a Context wraps, or null if the object is not a Context of an activity.
     */
    @Nullable
    public static Activity unwrapActivity(@Nullable Object object) {
        Object context = object;
        while (context instanceof ContextWrapper) {
            if (context instanceof Activity) {
                return (Activity) context;
            }
            Context base = ((ContextWrapper) context).getBaseContext();
            if (base == context) break;
            context = base;
        }
        return null;
    }

    /**
     * Activity that was resumed last.
     */
    private static WeakReference<Activity> frontActivityRef = new WeakReference<>(null);
    private static boolean isTrackingActivities;

    private static final class FrontActivityTracker implements Application.ActivityLifecycleCallbacks {
        @Override
        public void onActivityResumed(@NonNull Activity activity) {
            frontActivityRef = new WeakReference<>(activity);
        }

        @Override
        public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle state) {
        }

        @Override
        public void onActivityStarted(@NonNull Activity activity) {
        }

        @Override
        public void onActivityPaused(@NonNull Activity activity) {
        }

        @Override
        public void onActivityStopped(@NonNull Activity activity) {
        }

        @Override
        public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle state) {
        }

        @Override
        public void onActivityDestroyed(@NonNull Activity activity) {
        }
    }

    /**
     * Injection point.
     */
    public static void onMainActivityCreated(Activity activity) {
        try {
            frontActivityRef = new WeakReference<>(activity);
            if (!isTrackingActivities) {
                isTrackingActivities = true;
                activity.getApplication().registerActivityLifecycleCallbacks(new FrontActivityTracker());
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onMainActivityCreated failure", ex);
        }
    }

    private static boolean isUsable(@Nullable Activity activity) {
        return activity != null && !activity.isFinishing() && !activity.isDestroyed();
    }

    /**
     * @return The activity that was resumed last, or the last created activity if it is gone.
     *         The last created activity can be destroyed, such as after backing out of a link
     *         that was opened in a second MainActivity.
     */
    @Nullable
    public static Activity getFrontActivity() {
        Activity front = frontActivityRef.get();
        return isUsable(front) ? front : Utils.getActivity();
    }

    /**
     * @return The given activity, or the front activity if the given one is null or gone.
     */
    @Nullable
    private static Activity activityOrFront(@Nullable Activity activity) {
        return isUsable(activity) ? activity : getFrontActivity();
    }

    /**
     * Opens the Morphe settings from app code that has no activity.
     */
    public static void openSettings() {
        openSettings(null);
    }

    /**
     * Opens the Morphe settings on the given activity, or on the front activity if it is gone.
     */
    public static void openSettings(@Nullable Activity preferred) {
        Activity activity = activityOrFront(preferred);
        if (RedditSettingsStyle.isModernStyle()) {
            showSettingsDialog(activity);
        } else if (activity != null) { // 2026.24.0 and older.
            activity.startActivity(initializeByIntent(activity));
        }
    }

    /**
     * Injection point.
     * 2026.46.0+
     *
     * @param original The original header composable of Reddit's Compose settings list, or null.
     * @return A header composable that renders the original header (if any) and the Morphe search bar.
     */
    @SuppressWarnings("unchecked")
    public static Function2<Object, Object, Object> getSettingsHeader(@Nullable Function2<?, ?, ?> original) {
        if (original instanceof SettingsSearchHeaderComposable) {
            return (Function2<Object, Object, Object>) original;
        }
        if (original == null) {
            return SettingsSearchHeaderComposable.EMPTY;
        }
        return new SettingsSearchHeaderComposable((Function2<Object, Object, Object>) original);
    }

    /**
     * Shows the Morphe settings on top of the current screen.
     */
    public static void showSettingsDialog(@Nullable Activity activity) {
        showSettingsDialog(activity, false);
    }

    /**
     * Shows the Morphe settings on top of the current screen.
     *
     * @param openSearch If the search opens with the settings.
     */
    public static void showSettingsDialog(@Nullable Activity activity, boolean openSearch) {
        try {
            if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
                Logger.printDebug(() -> "No activity to show the settings");
                return;
            }

            FragmentManager fragmentManager = activity.getFragmentManager();
            if (fragmentManager.isStateSaved()) {
                Logger.printDebug(() -> "Activity state is saved, cannot show the settings");
                return;
            }
            // Ignore fast double taps.
            if (fragmentManager.findFragmentByTag(MORPHE_SETTINGS_DIALOG_TAG) != null) {
                return;
            }

            MorpheSettingsDialog dialog = new MorpheSettingsDialog();
            if (openSearch) {
                Bundle args = new Bundle();
                args.putBoolean(ARG_OPEN_SEARCH, true);
                dialog.setArguments(args);
            }
            dialog.show(fragmentManager, MORPHE_SETTINGS_DIALOG_TAG);
        } catch (Exception ex) {
            Logger.printException(() -> "showSettingsDialog failure", ex);
        }
    }

    /**
     * Reddit can use a theme that differs from the device night mode.
     * The configuration of the activity has the theme the app is showing.
     */
    private static void updateDarkModeStatus(Activity activity) {
        if (activity == null) return;
        final int nightMode = activity.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        if (nightMode != Configuration.UI_MODE_NIGHT_UNDEFINED) {
            Utils.setIsDarkModeEnabled(nightMode == Configuration.UI_MODE_NIGHT_YES);
        }
    }

    /**
     * Placeholder that is replaced during patching with a call to the icon composable of the app.
     * Not private, so the nested class calls it directly and not through a synthetic accessor.
     * 2026.30.0+
     *
     * @param composer Compose composer.
     * @param resourceId Vector drawable resource of the icon.
     */
    static void drawSettingIcon(Object composer, int resourceId) {
        // Replaced during patching.
    }

    /**
     * Placeholder that is replaced during patching with a call to Compose AndroidView.
     * Not private, so the nested class calls it directly and not through a synthetic accessor.
     * 2026.46.0+
     *
     * @param composer Compose composer.
     * @param factory  View factory Function1<Context, View>.
     */
    static void drawSearchBar(Object composer, Object factory) {
        // Replaced during patching.
    }

    /**
     * Header of the Reddit settings list: the original header, if any, and the Morphe search bar.
     * Equal headers let Compose skip redrawing the list.
     * 2026.46.0+
     */
    static final class SettingsSearchHeaderComposable implements Function2<Object, Object, Object> {
        static final SettingsSearchHeaderComposable EMPTY = new SettingsSearchHeaderComposable(null);

        // Must use anonymous declaration so the extension shrinker keeps invoke().
        // noinspection Convert2Lambda
        private static final Function1<Object, Object> SEARCH_BAR_FACTORY = new Function1<>() {
            @Override
            public Object invoke(Object context) {
                try {
                    return createSearchBarView((Context) context);
                } catch (Exception ex) {
                    Logger.printException(() -> "createSearchBarView failure", ex);
                    return new View((Context) context);
                }
            }
        };

        @Nullable
        private final Function2<Object, Object, Object> original;

        SettingsSearchHeaderComposable(@Nullable Function2<Object, Object, Object> original) {
            this.original = original;
        }

        @Override
        public Object invoke(Object composer, Object changed) {
            try {
                if (original != null) {
                    original.invoke(composer, changed);
                }
                drawSearchBar(composer, SEARCH_BAR_FACTORY);
            } catch (Exception ex) {
                Logger.printException(() -> "SettingsSearchHeaderComposable failure", ex);
            }
            return null;
        }

        @Override
        public boolean equals(@Nullable Object other) {
            if (this == other) return true;
            if (!(other instanceof SettingsSearchHeaderComposable that)) return false;
            return Objects.equals(original, that.original);
        }

        @Override
        public int hashCode() {
            return Objects.hashCode(original);
        }
    }

    /**
     * Number of search bars of the Reddit settings that are on screen.
     */
    private static int settingsSearchBarsShown;

    /**
     * @return If the search bar of the Reddit settings is on screen. The Morphe settings opened
     *         from there then do not animate again.
     */
    public static boolean isSettingsSearchBarShown() {
        return settingsSearchBarsShown > 0;
    }

    private static View createSearchBarView(Context context) {
        Activity activity = activityOrFront(unwrapActivity(context));
        updateDarkModeStatus(activity);
        if (RedditSettingsStyle.isModernStyle()) {
            RedditSettingsStyle.loadThemeColors(activity);
        }

        FrameLayout container = new FrameLayout(context);
        container.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        LinearLayout pill = new LinearLayout(context);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPaddingRelative(Dim.dp16, 0, Dim.dp16, 0);
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(Dim.dp24);
        background.setColor(RedditSearchViewController.getRedditSearchFieldColor());
        final boolean aiSearchOn = SettingsAssistantPatch.isPatchIncluded()
                && RedditSettingsAssistantHost.isAiSearchOn();
        AiSearchBorderDrawable border = aiSearchOn ? new AiSearchBorderDrawable(background) : null;
        pill.setBackground(border != null ? border : background);
        pill.setContentDescription(str("morphe_settings_search_idle_description"));
        pill.setClickable(true);
        pill.setFocusable(true);
        LanguageDirection.apply(pill);
        pill.setOnClickListener(v ->
                showSettingsDialog(activityOrFront(unwrapActivity(v.getContext())), true));
        pill.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            private boolean spun;

            @Override
            public void onViewAttachedToWindow(View view) {
                settingsSearchBarsShown++;
                // Spin once per search bar, like the search bar of the Morphe settings.
                if (border != null && !spun && !RedditSettingsAssistantHost.isGuideDismissed()) {
                    spun = true;
                    border.startSpin();
                }
            }

            @Override
            public void onViewDetachedFromWindow(View view) {
                settingsSearchBarsShown--;
                if (border != null) {
                    border.cancelAnimation();
                }
            }
        });

        ImageView searchIcon = new ImageView(context);
        Drawable iconDrawable = BaseSearchViewController.getSearchIconDrawable();
        iconDrawable.setTint(RedditSettingsStyle.getTextColor());
        searchIcon.setImageDrawable(aiSearchOn ? new AiSearchIconDrawable(iconDrawable) : iconDrawable);
        searchIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(Dim.dp20, Dim.dp20);
        iconParams.setMarginEnd(Dim.dp12);
        pill.addView(searchIcon, iconParams);

        TextView hint = new TextView(context);
        hint.setText(BaseSearchViewController.getSearchHint());
        hint.setTextColor(RedditSettingsStyle.secondaryColor());
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        hint.setSingleLine(true);
        hint.setEllipsize(TextUtils.TruncateAt.END);
        pill.addView(hint, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        FrameLayout.LayoutParams pillParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                Dim.dp48
        );
        pillParams.setMargins(Dim.dp16, Dim.dp8, Dim.dp16, Dim.dp8);
        container.addView(pill, pillParams);

        return container;
    }

    static final class MorpheIconComposable implements Function2<Object, Object, Object> {
        private int iconResourceId = -1;

        @Override
        public Object invoke(Object composer, Object changed) {
            if (iconResourceId < 0) {
                iconResourceId = ResourceUtils.getDrawableIdentifier(MORPHE_SETTINGS_ICON_DRAWABLE);
            }
            if (iconResourceId != 0) {
                drawSettingIcon(composer, iconResourceId);
            }
            return null;
        }
    }

    public static class MorpheSettingsDialog extends DialogFragment {
        private static final int LAYOUT_MORPHE_SETTINGS_SEARCH_BAR = ResourceUtils.getIdentifierOrThrow(
                ResourceType.LAYOUT, "morphe_settings_search_bar");

        private static WeakReference<RedditSearchViewController> currentSearchViewController =
                new WeakReference<>(null);

        @Nullable
        public static RedditSearchViewController getCurrentSearchViewController() {
            return currentSearchViewController.get();
        }

        @Nullable
        private RedditSearchViewController searchViewController;

        @Override
        public void onCreate(Bundle savedInstanceState) {
            super.onCreate(savedInstanceState);
            // Also runs when the dialog is restored after the app theme changes.
            updateDarkModeStatus(getActivity());
            if (RedditSettingsStyle.isModernStyle()) {
                RedditSettingsStyle.loadThemeColors(getActivity());
            }
            // The preference widgets use the text colors of the theme.
            setStyle(STYLE_NO_TITLE, Utils.isDarkModeEnabled()
                    ? android.R.style.Theme_DeviceDefault_NoActionBar
                    : android.R.style.Theme_DeviceDefault_Light_NoActionBar);
        }

        @Override
        public Dialog onCreateDialog(Bundle savedInstanceState) {
            return new Dialog(getActivity(), getTheme()) {
                @Override
                @SuppressLint("GestureBackNavigation")
                public void onBackPressed() {
                    if (searchViewController != null && searchViewController.handleBackPress()) {
                        return;
                    }
                    closeSettings();
                }
            };
        }

        /**
         * Closes the settings, after first showing the restart dialog if a changed setting requires it.
         */
        private void closeSettings() {
            if (!AbstractPreferenceFragment.showRestartDialogIfNeeded(getActivity())) {
                dismiss();
            }
        }

        @Override
        public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
            Activity activity = getActivity();
            final int appBackgroundColor = RedditSettingsStyle.getSettingsBackgroundColor();

            // Ensure the dialog window fills the screen and shows the status bar.
            Window window = Objects.requireNonNull(getDialog().getWindow());
            RedditSettingsStyle.styleWindow(window);

            LinearLayout linearLayout = new LinearLayout(activity);
            linearLayout.setLayoutParams(new LinearLayout.LayoutParams(-1, -1));
            linearLayout.setOrientation(LinearLayout.VERTICAL);
            linearLayout.setBackgroundColor(appBackgroundColor);
            linearLayout.setFitsSystemWindows(true);

            final int actionBarSize = RedditSettingsStyle.getActionBarSize(activity);

            // Holds the toolbar and the search bar that is shown over it.
            FrameLayout toolbarParent = new FrameLayout(activity);
            toolbarParent.setLayoutParams(new LinearLayout.LayoutParams(-1, actionBarSize));
            toolbarParent.setBackgroundColor(appBackgroundColor);
            RedditSettingsStyle.applyToolbarElevation(toolbarParent);

            Toolbar toolbar = RedditSettingsStyle.createToolbar(activity, getSettingLabel(), this::closeSettings);
            toolbarParent.addView(toolbar);

            FrameLayout searchContainer = (FrameLayout) inflater.inflate(
                    LAYOUT_MORPHE_SETTINGS_SEARCH_BAR, toolbarParent, false);
            toolbarParent.addView(searchContainer);
            linearLayout.addView(toolbarParent);

            final int fragmentId = View.generateViewId();
            FrameLayout fragmentContainer = new FrameLayout(activity);
            fragmentContainer.setId(fragmentId);
            linearLayout.addView(fragmentContainer, new LinearLayout.LayoutParams(-1, -1));

            RedditPreferenceFragment fragment = new RedditPreferenceFragment();
            getChildFragmentManager().beginTransaction()
                    .replace(fragmentId, fragment)
                    .commit();

            searchViewController = new RedditSearchViewController(activity, window, toolbar,
                    searchContainer, fragmentContainer, fragment, this::closeSettings);
            currentSearchViewController = new WeakReference<>(searchViewController);
            fragment.setSearchViewController(searchViewController);
            if (SettingsAssistantPatch.isPatchIncluded()) {
                RedditSettingsAssistantHost.attach(searchViewController);
            }

            Bundle args = getArguments();
            if (savedInstanceState == null && args != null && args.getBoolean(ARG_OPEN_SEARCH)) {
                args.remove(ARG_OPEN_SEARCH);
                searchContainer.post(searchViewController::openSearch);
            }

            return linearLayout;
        }

        @Override
        public void onDestroyView() {
            if (currentSearchViewController.get() == searchViewController) {
                currentSearchViewController.clear();
            }
            if (SettingsAssistantPatch.isPatchIncluded()) {
                RedditSettingsAssistantHost.closeAssistant();
            }
            if (searchViewController != null) {
                if (searchViewController.isSearchActive()) {
                    searchViewController.closeSearch();
                }
                searchViewController = null;
            }
            super.onDestroyView();
        }
    }
}
