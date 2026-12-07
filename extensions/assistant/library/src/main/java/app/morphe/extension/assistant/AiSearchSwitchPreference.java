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

import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.SharedSettings;
import app.morphe.extension.shared.settings.preference.BooleanSettingPreference;
import app.morphe.extension.shared.ui.CustomDialog;

/**
 * The AI search switch. Turning it off asks if the downloaded search model should be deleted.
 * The summary names the model that AI search uses: Gemini Nano if the phone has it, otherwise
 * the downloaded EmbeddingGemma model.
 * On phones that can't run AI search it is shown off and disabled, with a summary that says why.
 * The saved value is kept, so it still applies after a settings import on another phone.
 */
@SuppressWarnings({"unused", "deprecation"})
public final class AiSearchSwitchPreference extends BooleanSettingPreference {

    public AiSearchSwitchPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }
    public AiSearchSwitchPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }
    public AiSearchSwitchPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }
    public AiSearchSwitchPreference(Context context) {
        super(context);
    }

    /**
     * For a preference made in code.
     */
    public AiSearchSwitchPreference(Context context, BooleanSetting setting) {
        super(context, setting);
    }

    /**
     * Set while the switch is shown off on a phone that can't run AI search. setChecked also
     * saves the value, and the saved value must be kept.
     */
    private boolean showingOffOnly;

    @Override
    public void updateFromSetting() {
        super.updateFromSetting();
        if (!SharedSettings.SETTINGS_AI_SEARCH.isAvailable()) {
            showingOffOnly = true;
            try {
                setChecked(false);
            } finally {
                showingOffOnly = false;
            }
            setSummary(str("morphe_settings_ai_search_summary_unavailable"));
        } else {
            // Gemini Nano is checked the first time the search opens. Until then the downloaded
            // model is named, as most phones use it.
            setSummary(str(AssistantModel.hasGeminiLastStatus()
                    ? "morphe_settings_ai_search_summary_gemini_nano"
                    : "morphe_settings_ai_search_summary_embedding_gemma"));
        }
    }

    @Override
    protected void onClick() {
        Context context = getContext();
        // Checked before the switch changes, as turning it off closes the search model.
        boolean askToDelete = isChecked() && AssistantLocalModel.isModelInstalled(context);
        super.onClick();
        if (askToDelete && !isChecked()) {
            showDeleteDialog(context);
        }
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

    @Override
    protected boolean persistBoolean(boolean value) {
        if (showingOffOnly) {
            return true;
        }
        return super.persistBoolean(value);
    }
}
