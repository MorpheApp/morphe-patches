/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7091
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.database.DataSetObserver;
import android.preference.Preference;
import android.preference.PreferenceManager;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ListAdapter;
import android.widget.TextView;
import android.widget.WrapperListAdapter;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * Names the settings that a grayed out preference depends on, in the last line of its summary,
 * and leads to them if the preference is tapped.
 * <p>
 * The line is only added to the shown row. Many preferences compute their summary or
 * replace it with the selected value, so the summary itself cannot hold it.
 */
@SuppressWarnings("deprecation")
public final class DependencyHint {

    /**
     * @return The adapter of a settings screen, with the hint added to its rows.
     */
    static ListAdapter wrap(ListAdapter adapter) {
        // A subclass can put its own adapter around the one with the hints.
        return adapter == null || adapter instanceof WrapperListAdapter ? adapter : new HintAdapter(adapter);
    }

    private record HintAdapter(ListAdapter adapter) implements WrapperListAdapter {

        @Override
        public ListAdapter getWrappedAdapter() {
            return adapter;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View view = adapter.getView(position, convertView, parent);
            if (adapter.getItem(position) instanceof Preference preference
                    && view.findViewById(android.R.id.summary) instanceof TextView summaryView) {
                appendTo(summaryView, preference);
            }
            return view;
        }

        @Override
        public boolean areAllItemsEnabled() {
            return adapter.areAllItemsEnabled();
        }

        @Override
        public boolean isEnabled(int position) {
            // A tap on a grayed out row leads to what it depends on. The preference itself ignores the tap.
            return adapter.isEnabled(position) || adapter.getItem(position) instanceof Preference preference
                    && !getDependencies(preference).isEmpty();
        }

        @Override
        public void registerDataSetObserver(DataSetObserver observer) {
            adapter.registerDataSetObserver(observer);
        }

        @Override
        public void unregisterDataSetObserver(DataSetObserver observer) {
            adapter.unregisterDataSetObserver(observer);
        }

        @Override
        public int getCount() {
            return adapter.getCount();
        }

        @Override
        public Object getItem(int position) {
            return adapter.getItem(position);
        }

        @Override
        public long getItemId(int position) {
            return adapter.getItemId(position);
        }

        @Override
        public boolean hasStableIds() {
            return adapter.hasStableIds();
        }

        @Override
        public int getItemViewType(int position) {
            return adapter.getItemViewType(position);
        }

        @Override
        public int getViewTypeCount() {
            return adapter.getViewTypeCount();
        }

        @Override
        public boolean isEmpty() {
            return adapter.isEmpty();
        }
    }

    private DependencyHint() {
    }

    /**
     * @param summaryView The summary of the preference, already filled in for this preference.
     */
    public static void appendTo(TextView summaryView, Preference preference) {
        String hint = getHint(preference);
        if (hint == null) {
            return;
        }

        // The view of a preference without a summary is hidden, and still has the text of another row.
        CharSequence summary = summaryView.getVisibility() == View.VISIBLE ? summaryView.getText() : null;
        summaryView.setText(Utils.isEmpty(summary) ? hint : summary + "\n" + hint);
        summaryView.setVisibility(View.VISIBLE);
    }

    /**
     * Opens the preference that a grayed out preference depends on. If there are more, the user picks one,
     * as any of them can be the reason.
     *
     * @param navigate Shows the preference on its screen.
     * @return If the preference is grayed out and depends on something in the settings.
     */
    public static boolean openDependency(Preference preference, Consumer<Preference> navigate) {
        List<Preference> dependencies = getDependencies(preference);
        if (dependencies.isEmpty()) {
            return false;
        }
        if (dependencies.size() == 1) {
            navigate.accept(dependencies.get(0));
            return true;
        }

        Context context = preference.getContext();
        CustomDialog dialog = new CustomDialog.Builder(context)
                .setTitle(str("morphe_settings_depends_on_title"))
                .setCancelButton()
                .build();
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        for (Preference dependency : dependencies) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Dim.dp36);
            params.topMargin = Dim.dp8;
            content.addView(CustomDialog.createButton(context, getTitle(dependency), () -> {
                dialog.dismiss();
                navigate.accept(dependency);
            }), params);
        }
        dialog.addScrollableContent(content);
        dialog.show();
        return true;
    }

    /**
     * @return The hint, or null if the preference has no {@link #getDependencies(Preference) dependencies}.
     */
    @Nullable
    private static String getHint(Preference preference) {
        Set<String> titles = new LinkedHashSet<>();
        for (Preference dependency : getDependencies(preference)) {
            titles.add(getTitle(dependency).toString());
        }
        return titles.isEmpty() ? null : str("morphe_settings_depends_on", String.join(", ", titles));
    }

    private static CharSequence getTitle(Preference preference) {
        return NewIndicatorSpan.removeFrom(preference.getTitle());
    }

    /**
     * @return The preferences that a grayed out preference depends on. Empty if the preference is available
     *         or depends on nothing in the settings, such as only on the Android version.
     */
    private static List<Preference> getDependencies(Preference preference) {
        if (preference.isEnabled()) {
            return Collections.emptyList();
        }

        // All switches of a dialog are off limits if its row is grayed out, usually for the same reason.
        Preference settingPreference = preference instanceof SwitchesDialogPreference dialog
                && dialog.getPreferenceCount() > 0 ? dialog.getPreference(0) : preference;
        Setting<?> setting = Setting.getSettingFromPath(settingPreference.getKey());
        PreferenceManager manager = preference.getPreferenceManager();
        if (setting == null || manager == null || setting.isAvailable()) {
            return Collections.emptyList();
        }

        List<Preference> dependencies = new ArrayList<>();
        for (Setting<?> parent : setting.getParentSettings()) {
            // The parent is missing if its patch is not included.
            Preference parentPreference = manager.findPreference(parent.key);
            if (parentPreference != null && !Utils.isEmpty(getTitle(parentPreference))
                    && !dependencies.contains(parentPreference)) {
                dependencies.add(parentPreference);
            }
        }
        return dependencies;
    }
}
