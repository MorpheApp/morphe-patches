/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6591
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.settings.preference.MultiChoiceDialog;
import app.morphe.extension.shared.settings.preference.MultiChoiceDialog.Choice;
import app.morphe.extension.shared.settings.preference.SummaryLabels;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.utils.StringLists;
import app.morphe.extension.youtube.settings.DiscoveredNames;

/**
 * Picks the menu items a filter hides from the items that were seen in the menu. The key is the
 * setting of the filter, one name per line, and the items seen are in the setting of the same key
 * that ends with {@code _discovered}.
 */
@SuppressWarnings({"unused", "deprecation"})
public class FilterNamesPreference extends Preference {

    public FilterNamesPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    private StringSetting getFilterSetting() {
        return (StringSetting) Objects.requireNonNull(Setting.getSettingFromPath(getKey()));
    }

    private DiscoveredNames getDiscovered() {
        return new DiscoveredNames((StringSetting) Objects.requireNonNull(
                Setting.getSettingFromPath(getKey() + "_discovered")));
    }

    /**
     * @return If the filter also hides the items that only contain a name, so a part of a name can be added.
     */
    protected boolean matchesPartOfName() {
        return false;
    }

    private EditText createPartOfNameField() {
        EditText field = CustomDialog.createEditText(getContext());
        field.setSingleLine(true);
        field.setHint(str("morphe_filter_names_add_text_hint"));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = Dim.dp8;
        field.setLayoutParams(params);
        return field;
    }

    /**
     * Newer layouts of some menus have no items the filter can see, so the list would stay empty.
     */
    private boolean canPickOrAddNames() {
        return matchesPartOfName()
                || !Utils.getFilterStrings(getFilterSetting()).isEmpty()
                || !getDiscovered().get().isEmpty();
    }

    @Override
    public boolean isEnabled() {
        return super.isEnabled() && canPickOrAddNames();
    }

    @Override
    public CharSequence getSummary() {
        if (!canPickOrAddNames()) return str("morphe_filter_names_discovered_hint");
        List<String> filters = Utils.getFilterStrings(getFilterSetting());
        return filters.isEmpty()
                ? str(getKey() + "_summary")
                : SummaryLabels.join(filters);
    }

    @Override
    protected void onClick() {
        StringSetting setting = getFilterSetting();
        List<String> saved = Utils.getFilterStrings(setting);
        // A name the menu does not have keeps its entry, such as an added part of a name.
        Set<String> names = new LinkedHashSet<>(saved);
        names.addAll(getDiscovered().get());
        List<Choice> choices = new ArrayList<>(names.size());
        for (String name : names) {
            choices.add(new Choice(name, name));
        }

        EditText partOfName = matchesPartOfName() ? createPartOfNameField() : null;
        MultiChoiceDialog.Builder dialog = new MultiChoiceDialog.Builder(getContext(), getTitle(), choices, saved)
                .setMessage(str("morphe_filter_names_discovered_hint"))
                .setOnSave(picked -> {
                    Set<String> filters = new LinkedHashSet<>(picked);
                    if (partOfName != null) {
                        // Pasted text can have line breaks, which separate the names of the setting.
                        for (String part : StringLists.splitDistinct(partOfName.getText().toString(), "\n")) {
                            if (filters.stream().noneMatch(part::equalsIgnoreCase)) filters.add(part);
                        }
                    }
                    if (filters.equals(new LinkedHashSet<>(saved))) return;
                    setting.save(String.join("\n", filters));
                    // The filters read their names once.
                    AbstractPreferenceFragment.setRestartNeeded();
                    notifyChanged();
                });
        if (partOfName != null) dialog.addContent(partOfName);
        dialog.show();
    }
}
