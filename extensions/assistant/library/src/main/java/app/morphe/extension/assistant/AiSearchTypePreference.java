/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.util.AttributeSet;

import java.util.Locale;

import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.SharedSettings;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.settings.search.AiSearchType;
import app.morphe.extension.shared.ui.CustomDialog;

/**
 * The AI search type list. Changing to a type that does not use the downloaded search model asks
 * if it should be deleted.
 * The summary names the model that AI search uses. The default type is not in the list, and uses
 * Gemini Nano if the phone has it, otherwise the downloaded Gemma embeddings model.
 * On phones that can't run AI search it is disabled, with a summary that says why.
 */
@SuppressWarnings({"unused", "deprecation"})
public final class AiSearchTypePreference extends CustomDialogListPreference {

    public AiSearchTypePreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }
    public AiSearchTypePreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }
    public AiSearchTypePreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }
    public AiSearchTypePreference(Context context) {
        super(context);
    }

    /**
     * For a preference made in code.
     */
    public AiSearchTypePreference(Context context, Setting<?> setting) {
        super(context, setting);
    }

    /**
     * Built each time, as the list dialog sets the picked entry as the summary.
     */
    @Override
    public CharSequence getSummary() {
        if (!SharedSettings.SETTINGS_AI_SEARCH_TYPE.isAvailable()) {
            return str("morphe_settings_ai_search_summary_unavailable");
        }
        if (SharedSettings.SETTINGS_AI_SEARCH_TYPE.get() == AiSearchType.NONE) {
            return str("morphe_settings_ai_search_type_entry_none");
        }
        // With the default type, Gemini Nano is checked the first time the search opens.
        // Until then the downloaded model is named, as most phones use it.
        return str(SettingsAssistant.namesGeminiNano()
                ? "morphe_settings_ai_search_summary_gemini_nano"
                : "morphe_settings_ai_search_summary_embedding_gemma");
    }

    /**
     * The default type is not in the list, so the dialog checks the type it uses now.
     */
    @Override
    public String getValue() {
        String value = super.getValue();
        return AiSearchType.DEFAULT.name().equals(value)
                ? SettingsAssistant.getActiveType().name()
                : value;
    }

    @Override
    protected boolean persistString(String value) {
        Context context = getContext();
        AiSearchType oldType = SharedSettings.SETTINGS_AI_SEARCH_TYPE.get();
        // Checked before the type changes, as changing it closes the search model.
        boolean modelInstalled = AssistantLocalModel.isModelInstalled(context);
        boolean persisted = super.persistString(value);
        AiSearchType newType = SharedSettings.SETTINGS_AI_SEARCH_TYPE.get();
        if (modelInstalled && newType != oldType && !SettingsAssistant.allowsLocalModel()
                // Gemini Nano falls back to the default type on phones without it.
                && (newType == AiSearchType.NONE || AssistantModel.hasGeminiLastStatus())) {
            showDeleteDialog(context);
        }
        return persisted;
    }

    private static void showDeleteDialog(Context context) {
        String size = AssistantLocalModel.formatSize(
                context, AssistantLocalModel.getDownloadSizeBytes());
        new CustomDialog.Builder(context)
                .setTitle(str("morphe_settings_ai_search_delete_title"))
                .setMessage(String.format(Locale.getDefault(),
                        str("morphe_settings_ai_search_delete_message"), size))
                .setOkButton(str("morphe_settings_ai_search_delete_confirm"),
                        () -> SettingsAssistant.removeDownload(context))
                .setNeutralButton(str("morphe_settings_ai_search_delete_keep"), () -> {})
                .show();
    }
}
