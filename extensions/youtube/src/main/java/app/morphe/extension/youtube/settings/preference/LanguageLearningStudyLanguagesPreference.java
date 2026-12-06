/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.app.AlertDialog;
import android.content.Context;
import android.preference.Preference;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.youtube.patches.languagelearning.LanguageLearningToolkit;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Picks the languages the viewer studies, the ones whose words are coloured and paused after.
 *
 * <p>A viewer who already speaks several languages wants help only with the one they are
 * studying, so this is a set rather than the single language the rest of the toolkit is aimed at.
 * Selecting nothing means every language, which is what makes the feature work before it is
 * configured.
 */
@SuppressWarnings({"deprecation", "unused"})
public class LanguageLearningStudyLanguagesPreference extends Preference {

    /**
     * Value of the language list entry meaning "whatever the app is set to", which is a target
     * language rather than a language a video can be spoken in.
     */
    private static final String LANGUAGE_APP_DEFAULT = "app";

    /**
     * Language names, ordered as they are shown.
     */
    private String[] names = new String[0];

    /**
     * Language codes, in the same order as {@link #names}.
     */
    private String[] codes = new String[0];

    public LanguageLearningStudyLanguagesPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        loadLanguages(context);
    }

    public LanguageLearningStudyLanguagesPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        loadLanguages(context);
    }

    public LanguageLearningStudyLanguagesPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        loadLanguages(context);
    }

    public LanguageLearningStudyLanguagesPreference(Context context) {
        super(context);
        loadLanguages(context);
    }

    private void loadLanguages(Context context) {
        try {
            String[] entries = context.getResources().getStringArray(ResourceUtils
                    .getIdentifierOrThrow(ResourceType.ARRAY, "morphe_vot_caption_language_entries"));
            String[] values = context.getResources().getStringArray(ResourceUtils
                    .getIdentifierOrThrow(ResourceType.ARRAY, "morphe_vot_caption_language_entry_values"));

            // The list is shared with the translation target setting, which offers regional
            // variants and an app default. A video is spoken in a language rather than in a
            // region of one, so the codes are reduced and the first of each kept.
            List<String> languageNames = new ArrayList<>(values.length);
            List<String> languageCodes = new ArrayList<>(values.length);
            Set<String> seen = new LinkedHashSet<>();

            for (int i = 0, length = Math.min(entries.length, values.length); i < length; i++) {
                String code = LanguageLearningToolkit.baseLanguage(values[i]);
                if (LANGUAGE_APP_DEFAULT.equals(code) || !seen.add(code)) {
                    continue;
                }
                languageNames.add(entries[i]);
                languageCodes.add(code);
            }

            names = languageNames.toArray(new String[0]);
            codes = languageCodes.toArray(new String[0]);
        } catch (Exception ex) {
            Logger.printException(() -> "Could not load the language list", ex);
        }

        updateSummary();
    }

    @Override
    protected void onClick() {
        try {
            Set<String> selected = selectedCodes();
            boolean[] checked = new boolean[codes.length];
            for (int i = 0; i < codes.length; i++) {
                checked[i] = selected.contains(codes[i]);
            }

            new AlertDialog.Builder(getContext())
                    .setTitle(getTitle())
                    .setView(languagePicker(checked))
                    .setPositiveButton(android.R.string.ok, (dialog, which) -> save(checked))
                    .setNegativeButton(android.R.string.cancel, null)
                    .setNeutralButton(str("morphe_language_learning_study_languages_all"),
                            (dialog, which) -> save(new boolean[codes.length]))
                    .show();
        } catch (Exception ex) {
            Logger.printException(() -> "Could not show the language picker", ex);
        }
    }

    /**
     * @return The language list with a field above it to find one by name.
     *
     * <p>The list the framework's multiple-choice dialog draws is every language there is, in one
     * scroll with nothing to search: finding the one being studied means knowing where it falls
     * in the list and reading. Typing two letters of its name is the whole of what is wanted here.
     */
    private View languagePicker(boolean[] checked) {
        Context context = getContext();

        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);

        EditText search = new EditText(context);
        search.setSingleLine();
        search.setHint(str("morphe_language_learning_study_languages_search"));
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        final int edge = dp(context, 16);
        search.setPadding(edge, dp(context, 8), edge, dp(context, 8));
        column.addView(search, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout rows = new LinearLayout(context);
        rows.setOrientation(LinearLayout.VERTICAL);

        ScrollView scroller = new ScrollView(context);
        scroller.addView(rows, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        column.addView(scroller, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 380)));

        fillLanguages(rows, checked, "");

        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence words, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence words, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable words) {
                fillLanguages(rows, checked, words.toString());
            }
        });

        return column;
    }

    /**
     * Fills the list with the languages whose name holds what was typed, keeping the ones already
     * chosen at the top so that what is being studied can be read at a glance.
     */
    private void fillLanguages(LinearLayout rows, boolean[] checked, String looking) {
        rows.removeAllViews();

        String wanted = looking.trim().toLowerCase();
        List<Integer> first = new ArrayList<>();
        List<Integer> rest = new ArrayList<>();

        for (int i = 0; i < names.length; i++) {
            if (!wanted.isEmpty() && !names[i].toLowerCase().contains(wanted)
                    && !codes[i].toLowerCase().startsWith(wanted)) {
                continue;
            }
            (checked[i] ? first : rest).add(i);
        }

        first.addAll(rest);
        for (int at : first) {
            rows.addView(languageRow(rows.getContext(), at, checked));
        }
    }

    private View languageRow(Context context, int at, boolean[] checked) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        final int edge = dp(context, 16);
        row.setPadding(edge, dp(context, 10), edge, dp(context, 10));

        TextView name = new TextView(context);
        name.setText(names[at]);
        name.setSingleLine();
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(name, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        CheckBox box = new CheckBox(context);
        box.setChecked(checked[at]);
        box.setClickable(false);
        box.setFocusable(false);
        row.addView(box);

        row.setOnClickListener(ignored -> {
            checked[at] = !checked[at];
            box.setChecked(checked[at]);
        });

        return row;
    }

    private static int dp(Context context, int of) {
        return Math.round(of * context.getResources().getDisplayMetrics().density);
    }

    private void save(boolean[] checked) {
        StringBuilder value = new StringBuilder();
        for (int i = 0; i < checked.length; i++) {
            if (!checked[i]) continue;
            if (value.length() != 0) value.append(',');
            value.append(codes[i]);
        }

        Settings.LANGUAGE_LEARNING_STUDY_LANGUAGES.save(value.toString());
        updateSummary();
    }

    private void updateSummary() {
        Set<String> selected = selectedCodes();
        if (selected.isEmpty()) {
            setSummary(str("morphe_language_learning_study_languages_summary_all"));
            return;
        }

        StringBuilder summary = new StringBuilder();
        for (int i = 0; i < codes.length; i++) {
            if (!selected.contains(codes[i])) continue;
            if (summary.length() != 0) summary.append(", ");
            summary.append(names[i]);
        }

        // A code with no entry left, from a language list that has since changed.
        setSummary(summary.length() == 0
                ? str("morphe_language_learning_study_languages_summary_all")
                : summary.toString());
    }

    private static Set<String> selectedCodes() {
        return LanguageLearningToolkit.studyLanguages();
    }
}
