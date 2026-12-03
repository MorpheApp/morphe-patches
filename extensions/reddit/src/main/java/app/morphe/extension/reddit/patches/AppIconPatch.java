/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2937
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Dialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.preference.Preference;
import android.util.Pair;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;

/**
 * Standalone app icon picker for the Reddit app.
 * <p>
 * Uses the exact activity-alias component names extracted from
 * AndroidManifest.xml in Reddit 2026.32.0.
 * <p>
 * IMPORTANT — component name format:
 *   The manifest registers aliases with short names (no leading dot, no package prefix):
 *     android:name="launcher.classic"
 *   Android stores these RAW in PackageManager. setComponentEnabledSetting must be called
 *   with ComponentName(PACKAGE, "launcher.classic"), NOT ComponentName(PACKAGE,
 *   "com.reddit.frontpage.launcher.classic"). The fully-qualified form is rejected with
 *   "Component class ... does not exist in com.reddit.frontpage".
 * <p>
 * IMPORTANT — icon loading:
 *   All aliases are disabled (android:enabled="false") in the manifest, so
 *   getActivityIcon() throws NameNotFoundException. Instead, we query
 *   GET_ACTIVITIES | GET_DISABLED_COMPONENTS and load icons directly from the
 *   app's Resources via ActivityInfo.icon. The per-alias webp files are confirmed
 *   present in res/mipmap-xxhdpi-v4/ in base.apk.
 * <p>
 * IMPORTANT — process restart:
 *   Android kills and restarts the app process when a launcher alias's enabled state
 *   changes. We show a confirmation dialog before applying so the user is not surprised.
 */
@SuppressWarnings({"deprecation", "unused"})
public class AppIconPatch {

    /**
     * Verified from AndroidManifest.xml in Reddit 2026.32.0.
     * componentName = the raw android:name value from the manifest (used directly in ComponentName).
     * For StartActivity the full class name is used since it IS a real class, not an alias.
     */
    public enum RedditIcon {
        DEFAULT(str("morphe_app_icon_default"), "launcher.default",
                "com.reddit.frontpage.StartActivity"),
        ALIEN_BLUE("Alien Blue", "launcher.alien_blue"),
        AMAZE_DOGE("Amaze Doge", "launcher.amazedoge"),
        ANIME("Anime", "launcher.chibi"),
        ASTRONAUT("Astronaut", "launcher.astronaut"),
        CLASSIC("Classic", "launcher.classic"),
        DOGE("Doge", "launcher.doge"),
        MECHA_SNOO("Mecha Snoo", "launcher.mechasnoo"),
        NEON("Neon", "launcher.neon"),
        OUTRUN("Outrun", "launcher.vaporwave"),
        PLANET("Planet", "launcher.planet"),
        REDDIT_GIFTS("Reddit Gifts", "launcher.redditgifts"),
        RETRO_CARTOON("Retro Cartoon", "launcher.retro"),
        ROCKET("Rocket", "launcher.rocket"),
        STOCKS("Stocks", "launcher.stocks"),
        SWEATER("Sweater", "launcher.pullover"),
        TO_THE_MOON("To the Moon", "launcher.tothemoon"),
        VITRUVIAN("Vitruvian", "launcher.vitruvian"),
        VOXELS("Voxels", "launcher.pixels"),
        WALL_STREET("Wall Street", "launcher.wallstreet"),
        WINTER("Winter", "launcher.brrr");

        public static List<RedditIcon> getAvailableIcons(Context context) {
            return Arrays.stream(values())
                    .filter(icon -> icon.isAvailable(context))
                    .collect(Collectors.toList());
        }

        // Additional Reddit limited time icons exist, but they should not be shown to the user.
        //
        // If the user selects a time limited icon and later upgrades to a version that no
        // longer has the icon, then the launcher will no longer show Reddit and clearing the
        // app data will not fix it. The only fix is to completely uninstall then reinstall.

        public final List<String> componentNames;
        public final String label;
        @Nullable
        private Boolean available;

        RedditIcon(String label, String... componentNames) {
            this.componentNames = List.of(componentNames);
            this.label = label;
        }

        public boolean isAvailable(Context context) {
            if (available != null) return available;
            return getIcon(context) != null;
        }

        private boolean matchesActivity(ActivityInfo aInfo) {
            if (aInfo.name == null) return false;
            for (String name : componentNames) {
                if (aInfo.name.equals(name) || aInfo.name.equals(PACKAGE + '.' + name)) {
                    return true;
                }
            }
            return false;
        }

        @Nullable
        public Drawable getIcon(Context context) {
            try {
                PackageManager pm = context.getPackageManager();
                Resources appRes = pm.getResourcesForApplication(PACKAGE);
                PackageInfo pInfo = pm.getPackageInfo(
                        PACKAGE,
                        PackageManager.GET_ACTIVITIES | PackageManager.MATCH_DISABLED_COMPONENTS);

                if (pInfo.activities != null) {
                    for (ActivityInfo aInfo : pInfo.activities) {
                        if (matchesActivity(aInfo)) {
                            if (aInfo.icon != 0) {
                                available = true;
                                return appRes.getDrawable(aInfo.icon, null);
                            }
                        }
                    }
                }
            } catch (Exception ex) {
                Logger.printInfo(() -> "Could not load icon for: " + componentNames, ex);
            }
            available = false;
            return null;
        }
    }

    // Cannot use hardcoded package name or icon picker is broken with cloned apps.
    private static final String PACKAGE = Utils.getContext().getPackageName();

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return true;
    }

    public static Preference getIconPreference(Context context) {
        RedditIcon currentComponent = detectCurrentIcon(context);

        Preference preference = new Preference(context);
        preference.setTitle(str("morphe_custom_branding_icon_title"));
        preference.setSummary(currentComponent == null
                ? str("morphe_app_icon_unknown")
                : currentComponent.label);
        preference.setOnPreferenceClickListener(pref -> {
            AppIconPatch.showIconPicker(context);
            return true;
        });
        return preference;
    }

    public static void showIconPicker(Context context) {
        RedditIcon currentComponent = detectCurrentIcon(context);
        showPickerDialog(context, currentComponent);
    }

    @Nullable
    private static RedditIcon detectCurrentIcon(Context context) {
        PackageManager pm = context.getPackageManager();
        for (RedditIcon icon : RedditIcon.getAvailableIcons(context)) {
            for (String name : icon.componentNames) {
                final int state = pm.getComponentEnabledSetting(
                        new ComponentName(PACKAGE, name));
                if (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                        || state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) {
                    return icon;
                }
            }
        }
        return null;
    }

    private static void showPickerDialog(Context context, @Nullable RedditIcon current) {
        List<RedditIcon> icons = RedditIcon.getAvailableIcons(context);
        IconAdapter adapter = new IconAdapter(context, icons, current);

        ListView listView = new ListView(context);
        listView.setId(android.R.id.list);
        listView.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        listView.setDividerHeight(0);
        listView.setAdapter(adapter);

        Pair<Dialog, LinearLayout> dialogPair = new CustomDialog.Builder(context)
                .setTitle(str("morphe_app_icon_choose_title"))
                .setCancelButton()
                .build();

        Dialog dialog = dialogPair.first;
        LinearLayout mainLayout = dialogPair.second;

        LinearLayout.LayoutParams listViewParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.0f);

        mainLayout.addView(listView, mainLayout.getChildCount() - 1, listViewParams);

        listView.setOnItemClickListener((parent, view, position, id) -> {
            dialog.dismiss();
            confirmAndApply(context, icons.get(position));
        });

        dialog.show();
    }

    private static void confirmAndApply(Context context, RedditIcon selected) {
        new CustomDialog.Builder(context)
                .setTitle(str("morphe_settings_restart_title"))
                .setMessage(str("morphe_settings_restart_dialog_message"))
                .setOkButton(str("morphe_settings_restart"), () -> applyIcon(context, selected))
                .setCancelButton()
                .show();
    }

    /**
     * Switch the active launcher alias.
     * <p>
     * Component names are passed RAW (as in the manifest) to ComponentName —
     * e.g. "launcher.classic", NOT "com.reddit.frontpage.launcher.classic".
     * Passing the fully-qualified form causes:
     *   "Component class com.reddit.frontpage.launcher.classic does not exist in com.reddit.frontpage"
     * because the PM looks up component names by their stored manifest value.
     */
    private static void applyIcon(Context context, RedditIcon selected) {
        try {
            PackageManager pm = context.getPackageManager();

            // Disable non-selected aliases.
            for (RedditIcon icon : RedditIcon.getAvailableIcons(context)) {
                if (icon == selected) continue;
                for (String name : icon.componentNames) {
                    pm.setComponentEnabledSetting(
                            new ComponentName(PACKAGE, name),
                            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                            PackageManager.DONT_KILL_APP);
                }
            }

            pm.setComponentEnabledSetting(
                    new ComponentName(PACKAGE, selected.componentNames.get(0)),
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    0);

        } catch (SecurityException ex) {
            // Should never happen, no need to localize text.
            new CustomDialog.Builder(context)
                    .setTitle("Permission Denied")
                    .setMessage("Could not change the app icon. Try reinstalling the patched app: " + ex.getMessage())
                    .setOkButton(context.getString(android.R.string.ok), () -> {})
                    .setCancelButton()
                    .show();
        } catch (Exception ex) {
            new CustomDialog.Builder(context)
                    .setTitle("Error")
                    .setMessage("Failed to apply app icon: " + ex.getMessage())
                    .setOkButton(context.getString(android.R.string.ok), () -> {})
                    .setCancelButton()
                    .show();
        }
    }

    private static class IconAdapter extends ArrayAdapter<RedditIcon> {
        @Nullable
        private final RedditIcon currentComponent;

        IconAdapter(Context ctx, List<RedditIcon> items, @Nullable RedditIcon current) {
            super(ctx, 0, items);
            currentComponent = current;
        }

        @NonNull
        @Override
        public View getView(int position, View convertView, @NonNull ViewGroup parent) {
            Context context = getContext();
            RedditIcon redditIcon = getItem(position);

            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(32, 20, 32, 20);
            row.setGravity(Gravity.CENTER_VERTICAL);

            ImageView checkIcon = new ImageView(context);
            checkIcon.setImageResource(CustomDialogListPreference.DRAWABLE_CHECKMARK);
            checkIcon.setColorFilter(ThemeUtils.getDialogTextColor());

            LinearLayout.LayoutParams checkParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            checkParams.gravity = Gravity.CENTER_VERTICAL;
            checkIcon.setLayoutParams(checkParams);
            checkIcon.setVisibility(redditIcon == currentComponent ? View.VISIBLE : View.INVISIBLE);
            row.addView(checkIcon);

            ImageView img = new ImageView(context);
            final int size = 112;
            LinearLayout.LayoutParams imgParams = new LinearLayout.LayoutParams(size, size);
            imgParams.setMarginStart(28);
            img.setLayoutParams(imgParams);

            Drawable iconDrawable = (redditIcon != null) ? redditIcon.getIcon(context) : null;
            if (iconDrawable == null) {
                try {
                    iconDrawable = context.getPackageManager().getApplicationIcon(PACKAGE);
                } catch (Exception ex) {
                    Logger.printException(() -> "Could not set icon", ex); // Should never happen.
                }
            }

            img.setImageDrawable(iconDrawable);
            img.setScaleType(ImageView.ScaleType.FIT_CENTER);
            row.addView(img);

            LinearLayout col = new LinearLayout(context);
            col.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams colParams = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            colParams.setMarginStart(28);
            colParams.gravity = Gravity.CENTER_VERTICAL;
            col.setLayoutParams(colParams);

            TextView title = new TextView(context);
            if (redditIcon != null) title.setText(redditIcon.label);
            title.setTextSize(15f);
            title.setTextColor(ThemeUtils.getDialogTextColor());
            col.addView(title);
            row.addView(col);

            return row;
        }
    }
}
