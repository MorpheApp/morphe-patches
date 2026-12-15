/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4868
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.Preference;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import app.morphe.extension.reddit.patches.FlairFiltersPatch;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.RegexFilters;
import app.morphe.extension.shared.settings.preference.MultiChoiceDialog;
import app.morphe.extension.shared.ui.CustomDialog;

/**
 * Chooses flair filters from the flairs seen in feeds, and from the current flair filters.
 */
@SuppressWarnings("deprecation")
public final class SeenFlairsPreference extends Preference {
    public SeenFlairsPreference(Context context) {
        super(context);

        setTitle(str("morphe_flair_filters_seen_title"));
        setSummary(str("morphe_flair_filters_seen_summary"));
        setOnPreferenceClickListener(preference -> {
            showDialog();
            return true;
        });
    }

    private void showDialog() {
        Context context = getContext();
        List<String> rules = RegexFilters.getRules(Settings.FLAIR_FILTERS.get());

        // The current flair filters first, then the seen flairs that are not filtered.
        List<String> choices = new ArrayList<>(rules);
        Set<String> filtered = new HashSet<>();
        for (String rule : rules) {
            filtered.add(FlairFiltersPatch.parseRule(rule));
        }
        List<String> seenFlairs = FlairFiltersPatch.getSeenFlairs();
        seenFlairs.sort(String.CASE_INSENSITIVE_ORDER);
        for (String flair : seenFlairs) {
            if (filtered.add(FlairFiltersPatch.parseRule(flair))) {
                choices.add(flair);
            }
        }

        if (choices.isEmpty()) {
            new CustomDialog.Builder(context)
                    .setTitle(str("morphe_flair_filters_seen_title"))
                    .setMessage(str("morphe_flair_filters_seen_empty"))
                    .setOkButton()
                    .show();
            return;
        }

        List<MultiChoiceDialog.Choice> entries = new ArrayList<>(choices.size());
        for (String choice : choices) {
            entries.add(new MultiChoiceDialog.Choice(choice, choice));
        }
        new MultiChoiceDialog.Builder(context, str("morphe_flair_filters_seen_title"), entries, rules)
                .setOnSave(selected -> {
                    if (!Objects.equals(selected, rules)) {
                        RegexFiltersPreference.saveRules(Settings.FLAIR_FILTERS, selected);
                    }
                })
                .show();
    }
}
