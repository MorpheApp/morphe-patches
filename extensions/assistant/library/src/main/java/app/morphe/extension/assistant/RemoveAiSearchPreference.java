/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;
import android.view.View;

import java.util.Locale;

import app.morphe.extension.shared.ui.CustomDialog;

/**
 * Deletes the downloaded search model. It is then only downloaded again if the user starts the
 * download from the search.
 */
@SuppressWarnings({"deprecation", "unused"})
public class RemoveAiSearchPreference extends Preference {
    public RemoveAiSearchPreference(Context context) {
        super(context);
        init();
    }

    public RemoveAiSearchPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        setPersistent(false);
        if (getTitle() == null) {
            setTitle(str("morphe_settings_assistant_model_remove"));
        }
        updateState();
    }

    private void updateState() {
        Context context = getContext();
        boolean installed = AssistantLocalModel.isModelInstalled(context);
        setSummary(installed || AssistantLocalModel.isDownloading()
                ? String.format(Locale.getDefault(), str("morphe_settings_ai_search_remove_summary"),
                        AssistantLocalModel.formatSize(context, AssistantLocalModel.getDownloadSizeBytes()))
                : str("morphe_settings_ai_search_remove_summary_none"));
        setEnabled(installed || AssistantLocalModel.isDownloading());
    }

    @Override
    protected void onBindView(View view) {
        updateState();
        super.onBindView(view);
    }

    @Override
    protected void onClick() {
        Context context = getContext();
        String size = AssistantLocalModel.formatSize(
                context, AssistantLocalModel.getDownloadSizeBytes());
        new CustomDialog.Builder(context)
                .setTitle(str("morphe_settings_assistant_model_remove_title"))
                .setMessage(String.format(Locale.getDefault(),
                        str("morphe_settings_assistant_model_remove_message"), size))
                .setOkButton(str("morphe_settings_assistant_model_remove_confirm"), () -> {
                    SettingsAssistant.removeDownload(context);
                    updateState();
                })
                .setCancelButton()
                .show();
    }
}
