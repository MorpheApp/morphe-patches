/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6591
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.preference.Preference;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.util.AttributeSet;

import java.text.Collator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.settings.preference.MultiChoiceDialog;
import app.morphe.extension.shared.settings.preference.MultiChoiceDialog.Choice;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Picks the app the YouTube Music buttons open. Apps that open YouTube Music links are listed first,
 * then the other installed apps. The setting keeps the package name, empty for Morphe Music.
 */
@SuppressWarnings({"unused", "deprecation"})
public class MusicAppPreference extends Preference {

    private static final String DEFAULT_APP = "";

    public MusicAppPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    private static String label(PackageManager pm, String packageName) {
        try {
            return pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString();
        } catch (PackageManager.NameNotFoundException ex) {
            return packageName;
        }
    }

    /**
     * @return The name, and the package below it in smaller and fainter text, as clones of an
     *         app have the same name.
     */
    private static CharSequence withPackage(String label, String packageName) {
        SpannableStringBuilder text = new SpannableStringBuilder(label).append('\n');
        final int start = text.length();
        text.append(packageName);
        final int fadedColor = (ThemeUtils.getDialogTextColor() & 0x00FFFFFF) | 0x99000000;
        text.setSpan(new ForegroundColorSpan(fadedColor), start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new RelativeSizeSpan(0.8f), start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return text;
    }

    private static Set<String> packagesOpening(PackageManager pm, String url) {
        Set<String> packages = new HashSet<>();
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE);
        for (ResolveInfo info : pm.queryIntentActivities(intent, 0)) {
            packages.add(info.activityInfo.packageName);
        }
        return packages;
    }

    @Override
    public CharSequence getSummary() {
        final String packageName = Settings.CUSTOM_MUSIC_PACKAGE_NAME.get().trim();
        return packageName.isEmpty()
                ? str("morphe_custom_music_package_name_entry_default")
                : label(getContext().getPackageManager(), packageName) + "\n" + packageName;
    }

    @Override
    protected void onClick() {
        Context context = getContext();
        PackageManager pm = context.getPackageManager();
        final String saved = Settings.CUSTOM_MUSIC_PACKAGE_NAME.get().trim();

        // Browsers open every link, so they are not counted as music apps.
        Set<String> musicApps = packagesOpening(pm, "https://music.youtube.com/watch?v=");
        musicApps.removeAll(packagesOpening(pm, "https://example.com/"));
        musicApps.remove(context.getPackageName());

        Map<String, String> musicChoices = new LinkedHashMap<>();
        Map<String, String> otherChoices = new LinkedHashMap<>();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo info : pm.queryIntentActivities(launcher, 0)) {
            final String packageName = info.activityInfo.packageName;
            if (packageName.equals(context.getPackageName())) continue;
            (musicApps.contains(packageName) ? musicChoices : otherChoices)
                    .computeIfAbsent(packageName, name -> label(pm, name));
        }
        // An app that is not installed anymore keeps its entry, so it is shown as picked.
        if (!saved.isEmpty() && !musicChoices.containsKey(saved) && !otherChoices.containsKey(saved)) {
            musicChoices.put(saved, label(pm, saved));
        }

        List<Choice> choices = new ArrayList<>();
        choices.add(new Choice(DEFAULT_APP, str("morphe_custom_music_package_name_entry_default")));
        Collator collator = Collator.getInstance();
        for (Map<String, String> group : List.of(musicChoices, otherChoices)) {
            List<Choice> sorted = new ArrayList<>();
            group.forEach((packageName, label) -> sorted.add(new Choice(packageName,
                    withPackage(label, packageName))));
            sorted.sort((first, second) -> collator.compare(first.label().toString(), second.label().toString()));
            choices.addAll(sorted);
        }

        new MultiChoiceDialog.Builder(context, getTitle(), choices, List.of(saved))
                .setSearch(str("morphe_custom_music_package_name_search"),
                        str("morphe_custom_music_package_name_no_matches"))
                .setSingleChoice()
                .setOnSave(picked -> {
                    final String packageName = picked.isEmpty() ? DEFAULT_APP : picked.get(0);
                    if (packageName.equals(saved)) return;
                    Settings.CUSTOM_MUSIC_PACKAGE_NAME.save(packageName);
                    AbstractPreferenceFragment.setRestartNeeded();
                    notifyChanged();
                })
                .show();
    }
}
