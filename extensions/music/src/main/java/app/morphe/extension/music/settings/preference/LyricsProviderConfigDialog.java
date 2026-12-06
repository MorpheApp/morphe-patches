/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Supplier;

import app.morphe.extension.music.patches.lyrics.derive.ProcessingProviders;
import app.morphe.extension.music.patches.lyrics.derive.OpenAIClient;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.translation.DeepLClient;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * The dialog behind a translation or romanization provider's name. Translation and romanization
 * share one configuration per service, so both lists open the same settings.
 */
@SuppressWarnings("unused")
final class LyricsProviderConfigDialog {

    private static final ExecutorService VALIDATION = Executors.newSingleThreadExecutor(
            runnable -> {
                final Thread thread = new Thread(runnable, "lyrics-provider-validate");
                thread.setDaemon(true);
                return thread;
            });

    private LyricsProviderConfigDialog() {
    }

    /**
     * @param prompt     the prompt the service is sent, or null for a service that does not read one.
     * @param rubyPrompt the prompt for the ruby, or null for a list that does not read it.
     */
    static void show(Activity context, String provider, @Nullable StringSetting prompt,
                     @Nullable StringSetting rubyPrompt, Runnable onSaved) {
        final Dialog dialog;
        try {
            dialog = switch (provider) {
                case ProcessingProviders.OPENAI_COMPATIBLE -> compatibleDialog(context, prompt, rubyPrompt, onSaved, onSaved);
                case ProcessingProviders.DEEPL -> deepLDialog(context, onSaved);
                default -> null;
            };
        } catch (WindowManager.BadTokenException ex) {
            Logger.printException(() -> "Could not show the provider settings dialog", ex);
            return;
        }
        if (dialog == null) {
            return;
        }
        try {
            dialog.show();
        } catch (WindowManager.BadTokenException ex) {
            Logger.printException(() -> "Could not show the provider settings dialog", ex);
        }
    }

    /** Calls back with whether the provider can answer with the stored settings. */
    static void validate(String provider, Consumer<Boolean> callback) {
        try {
            VALIDATION.execute(() -> {
                boolean valid = false;
                try {
                    switch (provider) {
                        case ProcessingProviders.OPENAI_COMPATIBLE -> valid = OpenAIClient.validateConfig(
                                Settings.LYRICS_AI_BASE_URL.get(),
                                Settings.LYRICS_AI_API_TOKEN.get(),
                                Settings.LYRICS_AI_MODEL.get());
                        case ProcessingProviders.DEEPL -> {
                            final String key = Settings.LYRICS_DEEPL_API_KEY.get();
                            valid = !key.isEmpty() && !DeepLClient.translate(
                                    Collections.singletonList("hello"), "EN", key).isEmpty();
                        }
                        default -> {
                        }
                    }
                } catch (Exception ex) {
                    Logger.printDebug(() -> "provider validation failed: " + provider, ex);
                }
                final boolean result = valid;
                Utils.runOnMainThread(() -> callback.accept(result));
            });
        } catch (Exception ex) {
            Logger.printException(() -> "provider validation failure: " + provider, ex);
            Utils.runOnMainThread(() -> callback.accept(false));
        }
    }

    /**
     * The OpenAI-compatible endpoint, shared by every feature that sends it requests.
     *
     * @param onSaved Runs after the settings are saved.
     * @param onReset Runs after the settings are reset, or null for nothing.
     */
    static Dialog compatibleDialog(Activity context, @Nullable StringSetting prompt,
                                   @Nullable StringSetting rubyPrompt,
                                   Runnable onSaved, @Nullable Runnable onReset) {
        return compatibleDialog(context, prompt, rubyPrompt,
                "morphe_music_lyrics_ai_config_prompt_label",
                "morphe_music_lyrics_ai_config_ruby_prompt_label",
                onSaved, onReset);
    }

    /** Shared endpoint config dialog with caller-supplied prompt labels. */
    static Dialog compatibleDialog(Activity context, @Nullable StringSetting prompt,
                                   @Nullable StringSetting secondPrompt,
                                   String promptLabelKey, String secondPromptLabelKey,
                                   Runnable onSaved, @Nullable Runnable onReset) {
        // Saved with the other fields, and tested before it is saved.
        final String[] selectedEffort = {Settings.LYRICS_AI_REASONING_EFFORT.get()};
        LinearLayout content = createContent(context);
        // The URL row is added last so the preset it triggers can fill the boxes above.
        EditText tokenInput = addInput(content,
                "morphe_music_lyrics_ai_config_api_token_label",
                Settings.LYRICS_AI_API_TOKEN.get(), true);
        final EditText[] urlBox = new EditText[1];
        EditText modelInput = addModelInput(content, Settings.LYRICS_AI_MODEL.get(),
                () -> urlBox[0] == null ? Collections.emptyList()
                        : OpenAIClient.fetchModels(urlBox[0].getText().toString().trim(),
                                tokenInput.getText().toString().trim()));
        EditText extraHeadersInput = addInput(content,
                "morphe_music_lyrics_ai_config_extra_headers_label",
                Settings.LYRICS_AI_EXTRA_HEADERS.get(), false);
        makeMultiLine(extraHeadersInput, 2, 5);
        setHint(extraHeadersInput, "morphe_music_lyrics_ai_config_extra_headers_hint");
        EditText extraBodyInput = addInput(content,
                "morphe_music_lyrics_ai_config_extra_body_label",
                Settings.LYRICS_AI_EXTRA_BODY.get(), false);
        makeMultiLine(extraBodyInput, 2, 5);
        setHint(extraBodyInput, "morphe_music_lyrics_ai_config_extra_body_hint");
        urlBox[0] = addBaseUrlInput(content, Settings.LYRICS_AI_BASE_URL.get(),
                preset -> applyPresetModel(preset, modelInput));
        final EditText urlInput = urlBox[0];
        addTestButton(context, content, () -> {
            final String url = urlInput.getText().toString().trim();
            if (url.isEmpty()) {
                Utils.showToastShort(str("morphe_music_lyrics_ai_config_status_invalid_url"));
                return;
            }
            final String model = modelInput.getText().toString().trim();
            if (model.isEmpty()) {
                Utils.showToastShort(str("morphe_music_lyrics_ai_config_status_invalid"));
                return;
            }
            // Tests what is typed, so headers and body that are not saved yet are sent too.
            final String token = tokenInput.getText().toString().trim();
            final String extraHeaders = extraHeadersInput.getText().toString().trim();
            final String extraBody = extraBodyInput.getText().toString().trim();
            testConnection(context, url, token, model, extraHeaders, extraBody, selectedEffort[0]);
        });
        addReasoningRow(content, selectedEffort);
        final PromptField promptField = addPromptSection(content, prompt, promptLabelKey);
        final PromptField rubyPromptField = addPromptSection(content, secondPrompt, secondPromptLabelKey);

        return createDialog(context,
                ProcessingProviders.OPENAI_COMPATIBLE_LABEL,
                content,
                () -> {
                    final String extraBody = extraBodyInput.getText().toString().trim();
                    Settings.LYRICS_AI_EXTRA_BODY.save(extraBody);
                    Settings.LYRICS_AI_EXTRA_HEADERS.save(
                            extraHeadersInput.getText().toString().trim());
                    Settings.LYRICS_AI_BASE_URL.save(urlInput.getText().toString().trim());
                    Settings.LYRICS_AI_API_TOKEN.save(tokenInput.getText().toString().trim());
                    Settings.LYRICS_AI_MODEL.save(modelInput.getText().toString().trim());
                    Settings.LYRICS_AI_REASONING_EFFORT.save(selectedEffort[0]);
                    promptField.save();
                    rubyPromptField.save();
                    onSaved.run();
                },
                () -> {
                    Settings.LYRICS_AI_BASE_URL.resetToDefault();
                    Settings.LYRICS_AI_API_TOKEN.resetToDefault();
                    Settings.LYRICS_AI_MODEL.resetToDefault();
                    Settings.LYRICS_AI_REASONING_EFFORT.resetToDefault();
                    Settings.LYRICS_AI_EXTRA_BODY.resetToDefault();
                    Settings.LYRICS_AI_EXTRA_HEADERS.resetToDefault();
                    promptField.reset();
                    rubyPromptField.reset();
                    if (onReset != null) {
                        onReset.run();
                    }
                },
                () -> !OpenAIClient.isValidExtraBody(
                        extraBodyInput.getText().toString().trim()),
                () -> !OpenAIClient.isValidExtraHeaders(
                        extraHeadersInput.getText().toString().trim()),
                () -> {
                    final String baseUrl = urlInput.getText().toString().trim();
                    return !baseUrl.isEmpty()
                            && !baseUrl.startsWith("http://")
                            && !baseUrl.startsWith("https://");
                });
    }

    /** Offered while the endpoint has not named the levels it takes. Empty sends none. */
    private static final String[] COMMON_REASONING_EFFORTS =
            {"", "low", "medium", "high", OpenAIClient.EFFORT_XHIGH};
    private static final String DEEPL_DASHBOARD_URL = "https://www.deepl.com/en/pro-account";

    private static Dialog deepLDialog(Activity context, Runnable onSaved) {
        LinearLayout content = createContent(context);
        EditText keyInput = addInput(content,
                "morphe_music_lyrics_ai_config_deepl_key_label",
                Settings.LYRICS_DEEPL_API_KEY.get(), true);

        final Button getKeyButton = CustomDialog.createButton(context,
                str("morphe_music_token_dialog_get_token"),
                () -> ThemedInput.openInBrowser(context, DEEPL_DASHBOARD_URL, "DeepL dashboard button"));
        final LinearLayout.LayoutParams getKeyParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Dim.dp36);
        getKeyParams.topMargin = Dim.dp12;
        content.addView(getKeyButton, getKeyParams);

        return createDialog(context,
                ProcessingProviders.DEEPL_LABEL,
                content,
                () -> {
                    Settings.LYRICS_DEEPL_API_KEY.save(keyInput.getText().toString().trim());
                    onSaved.run();
                },
                () -> {
                    Settings.LYRICS_DEEPL_API_KEY.resetToDefault();
                    onSaved.run();
                },
                () -> keyInput.getText().toString().trim().isEmpty());
    }

    /**
     * The prompt box and the setting behind it; a no-op customDialog when the service takes no prompt.
     */
    private record PromptField(@Nullable StringSetting setting, @Nullable EditText input) {

        void save() {
            if (setting == null || input == null) {
                return;
            }
            final String text = input.getText().toString().trim();
            if (text.isEmpty()) {
                setting.resetToDefault();
            } else {
                setting.save(text);
            }
            input.setText(setting.get());
        }

        void reset() {
            if (setting == null) {
                return;
            }
            setting.resetToDefault();
            if (input != null) {
                input.setText(setting.get());
            }
        }
    }

    /** The prompt box for a list whose service reads one; null for both members otherwise. */
    private static PromptField addPromptSection(LinearLayout content,
                                                @Nullable StringSetting prompt,
                                                String labelKey) {
        if (prompt == null) {
            return new PromptField(null, null);
        }
        final EditText input = addInput(content, labelKey, prompt.get(), false);
        makeMultiLine(input, 4, 8);
        content.addView(createHint(content.getContext(),
                "morphe_music_lyrics_ai_prompt_dialog_hint"));
        return new PromptField(prompt, input);
    }

    @SuppressWarnings("SameParameterValue")
    static TextView createHint(Context context, String textKey) {
        final int fg = ThemeUtils.getAppForegroundColor();
        TextView hint = new TextView(context);
        hint.setText(str(textKey));
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        hint.setTextColor((0x99 << 24) | (fg & 0x00FFFFFF));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = Dim.dp8;
        hint.setLayoutParams(params);
        return hint;
    }

    interface Validator {
        boolean invalid();
    }

    static Dialog createDialog(Activity context, String title, LinearLayout content,
                               Runnable save, Runnable reset,
                               @Nullable Validator... validators) {
        final CustomDialog customDialog = new CustomDialog.Builder(context)
                .setTitle(title)
                .setOkButton(str("morphe_settings_save"), () -> {
                    if (validators != null) {
                        for (Validator validator : validators) {
                            if (validator.invalid()) {
                                Utils.showToastShort(str(
                                        "morphe_music_lyrics_ai_config_status_invalid"));
                                return;
                            }
                        }
                    }
                    save.run();
                    Utils.showToastShort(str("morphe_music_lyrics_ai_config_toast_saved"));
                })
                .setNeutralButton(str("morphe_settings_reset"), () -> {
                    reset.run();
                    Utils.showToastShort(str("morphe_music_lyrics_ai_config_toast_reset"));
                })
                .build();

        final Dialog dialog = customDialog.getDialog();
        final ScrollView scrollView = new ScrollView(context);
        scrollView.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f);
        scrollParams.bottomMargin = Dim.dp12;
        customDialog.addContent(scrollView, scrollParams);
        return dialog;
    }

    static LinearLayout createContent(Context context) {
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        return content;
    }

    private static void testConnection(Activity context, String url, String token, String model,
                                       String extraHeaders, String extraBody, String effort) {
        Utils.showToastShort(str("morphe_music_lyrics_ai_config_status_validating"));
        Utils.runOnBackgroundThread(() -> {
            final String error = OpenAIClient.validationError(
                    url, token, model, extraHeaders, extraBody, effort);
            Utils.runOnMainThread(() -> {
                if (error == null) {
                    Utils.showToastShort(str("morphe_music_lyrics_ai_config_status_connected",
                            ProcessingProviders.OPENAI_COMPATIBLE_LABEL, model));
                    return;
                }
                // A dialog, because the reason often runs past the two lines a toast shows.
                try {
                    new CustomDialog.Builder(context)
                            .setTitle(ProcessingProviders.OPENAI_COMPATIBLE_LABEL)
                            .setMessage(str("morphe_music_lyrics_ai_config_status_failed_reason", error))
                            .setOkButton()
                            .show();
                } catch (WindowManager.BadTokenException ex) {
                    Logger.printException(() -> "Could not show the connection test result", ex);
                }
            });
        });
    }

    /**
     * Most presets name no model. Picking one of those keeps a model the user typed, and only
     * clears a model that came from another preset, since that model belongs to another service.
     */
    private static void applyPresetModel(ProcessingProviders.EndpointPreset preset, EditText modelInput) {
        final String presetModel = preset.model();
        if (!presetModel.isEmpty()) {
            modelInput.setText(presetModel);
            return;
        }
        final String current = modelInput.getText().toString().trim();
        for (ProcessingProviders.EndpointPreset other : ProcessingProviders.ENDPOINT_PRESETS) {
            if (!other.model().isEmpty() && other.model().equals(current)) {
                modelInput.setText("");
                return;
            }
        }
    }

    /** The endpoint box and its preset button, added at the top of the form. */
    private static EditText addBaseUrlInput(LinearLayout section, String value,
                                           Consumer<ProcessingProviders.EndpointPreset> onPresetPicked) {
        final Context context = section.getContext();
        EditText input = ThemedInput.create(context);
        input.setText(value);
        input.setHint(str("morphe_music_lyrics_ai_config_base_url_hint"));
        Button presets = Glyph.DOWN.create(context);
        presets.setContentDescription(str("morphe_music_lyrics_ai_config_base_url_presets"));
        presets.setOnClickListener(v -> {
            final List<ProcessingProviders.EndpointPreset> items =
                    new ArrayList<>(ProcessingProviders.ENDPOINT_PRESETS);
            items.sort(Comparator.comparing(ProcessingProviders.EndpointPreset::label,
                    String.CASE_INSENSITIVE_ORDER));
            final String[] labels = items.stream()
                    .map(ProcessingProviders.EndpointPreset::label)
                    .toArray(String[]::new);
            CustomDialogListPreference.createActionListDialog(context,
                    str("morphe_music_lyrics_ai_config_base_url_presets_title"),
                    labels, index -> {
                        final ProcessingProviders.EndpointPreset preset = items.get(index);
                        input.setText(preset.baseUrl());
                        input.setSelection(input.getText().length());
                        onPresetPicked.accept(preset);
                    }).show();
        });

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(input, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));
        LinearLayout.LayoutParams buttonParams = Glyph.DOWN.params();
        buttonParams.leftMargin = Dim.dp8;
        row.addView(presets, buttonParams);
        section.addView(row, 0);
        section.addView(createLabel(context, "morphe_music_lyrics_ai_config_base_url_label"), 0);
        return input;
    }

    /**
     * The reasoning effort sent with each request. Most endpoints do not say which levels a model
     * takes, so the common levels are offered until the endpoint names its own. A level the model
     * refuses falls back to a lower one or to none when a request is made.
     *
     * @param selectedEffort Holds the chosen level until the dialog is saved.
     */
    private static void addReasoningRow(LinearLayout section, String[] selectedEffort) {
        final Context context = section.getContext();
        final int fg = ThemeUtils.getAppForegroundColor();
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Dim.dp12, Dim.dp10, Dim.dp12, Dim.dp10);
        row.setBackground(CustomDialog.createRoundedBackground(10, ThemeUtils.getEditTextBackground()));

        TextView label = new TextView(context);
        label.setText(str("morphe_music_lyrics_ai_config_reasoning_effort"));
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        label.setTextColor(fg);
        row.addView(label, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView value = new TextView(context);
        value.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        value.setTextColor((0xAA << 24) | (fg & 0x00FFFFFF));
        value.setText(reasoningEffortLabel(selectedEffort[0]));
        row.addView(value, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = Dim.dp16;
        section.addView(row, params);

        final String[][] efforts = {COMMON_REASONING_EFFORTS};
        row.setOnClickListener(v -> {
            final String[] options = efforts[0];
            final CharSequence[] labels = new CharSequence[options.length];
            for (int i = 0; i < options.length; i++) {
                labels[i] = reasoningEffortLabel(options[i]);
            }
            CustomDialogListPreference.createListDialog(context,
                    str("morphe_music_lyrics_ai_config_reasoning_effort"), labels, options,
                    selectedEffort[0], index -> {
                        selectedEffort[0] = options[index];
                        value.setText(labels[index]);
                    }).show();
        });

        Utils.runOnBackgroundThread(() -> {
            final String[] supported = OpenAIClient.fetchReasoningEfforts(
                    Settings.LYRICS_AI_BASE_URL.get(), Settings.LYRICS_AI_API_TOKEN.get(),
                    Settings.LYRICS_AI_MODEL.get());
            if (supported.length == 0) {
                return;
            }
            final String[] listed = new String[supported.length + 1];
            listed[0] = "";
            System.arraycopy(supported, 0, listed, 1, supported.length);
            Utils.runOnMainThread(() -> efforts[0] = listed);
        });
    }

    private static String reasoningEffortLabel(String effort) {
        if (effort.isEmpty()) {
            return str("morphe_music_lyrics_ai_config_reasoning_effort_default");
        }
        if (effort.equalsIgnoreCase(OpenAIClient.EFFORT_XHIGH)) {
            return str("morphe_music_lyrics_ai_config_reasoning_effort_xhigh");
        }
        return Character.toUpperCase(effort.charAt(0)) + effort.substring(1);
    }

    static TextView createLabel(Context context, String textKey) {
        TextView label = new TextView(context);
        label.setText(str(textKey));
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        label.setTextColor(ThemeUtils.getAppForegroundColor());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = Dim.dp8;
        params.bottomMargin = Dim.dp4;
        label.setLayoutParams(params);
        return label;
    }

    /** A triangle reads as play for the action button and as a menu for the two drop-downs. */
    private enum Glyph {
        /** Filled, laid out along the line height so it reads like the app's own play icon. */
        PLAY('▶', 11),
        /** A small open arrow in the line's upper half, where a drop-down arrow sits. */
        DOWN('▾', 13);

        /** Circles, so they read as icon buttons rather than as one-letter labels. */
        private static final int SIZE_DP = 36;

        final char character;
        final int sizeSp;

        Glyph(char character, int sizeSp) {
            this.character = character;
            this.sizeSp = sizeSp;
        }

        Button create(Context context) {
            Button button = new Button(context);
            button.setText(String.valueOf(character));
            button.setAllCaps(false);
            button.setGravity(Gravity.CENTER);
            button.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
            button.setTextColor(ThemeUtils.getAppForegroundColor());
            button.setBackground(CustomDialog.createRoundedBackground(SIZE_DP / 2,
                    ThemeUtils.getEditTextBackground()));
            button.setPadding(0, 0, 0, 0);
            button.setMinWidth(0);
            button.setMinimumWidth(0);
            button.setMinHeight(0);
            button.setMinimumHeight(0);
            return button;
        }

        LinearLayout.LayoutParams params() {
            return new LinearLayout.LayoutParams(Dim.dp36, Dim.dp36);
        }
    }

    static EditText addInput(LinearLayout section, String labelKey, String value, boolean secret) {
        Context context = section.getContext();
        section.addView(createLabel(context, labelKey));
        EditText input = ThemedInput.create(context);
        if (secret) {
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        }
        input.setText(value);
        section.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return input;
    }

    static void makeMultiLine(EditText input, int minLines, int maxLines) {
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setSingleLine(false);
        input.setMinLines(minLines);
        input.setMaxLines(maxLines);
        input.setVerticalScrollBarEnabled(true);
    }

    /** A hint defaults to a fixed gray the dark theme leaves unreadable, so it follows the app. */
    static void setHint(EditText input, String hintKey) {
        input.setHint(str(hintKey));
        input.setHintTextColor((0x99 << 24) | (ThemeUtils.getAppForegroundColor() & 0x00FFFFFF));
    }

    /** A model name input with a button that lists the models the provider offers. */
    static EditText addModelInput(LinearLayout section, String value,
                                  Supplier<List<String>> fetchModels) {
        final Context context = section.getContext();
        section.addView(createLabel(context, "morphe_music_lyrics_ai_config_model_label"));

        EditText input = ThemedInput.create(context);
        input.setText(value);
        Button fetch = Glyph.DOWN.create(context);
        fetch.setContentDescription(str("morphe_music_lyrics_ai_config_fetch_models"));
        fetch.setOnClickListener(v -> {
            Utils.showToastShort(str("morphe_music_lyrics_ai_config_fetching_models"));
            Utils.runOnBackgroundThread(() -> {
                List<String> models;
                try {
                    models = fetchModels.get();
                } catch (Exception ex) {
                    Logger.printDebug(() -> "Could not fetch the models", ex);
                    models = null;
                }
                final List<String> fetched = models;
                Utils.runOnMainThread(() -> showModelPicker(context, fetched, input));
            });
        });

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(input, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));
        LinearLayout.LayoutParams buttonParams = Glyph.DOWN.params();
        buttonParams.leftMargin = Dim.dp8;
        row.addView(fetch, buttonParams);
        section.addView(row);
        return input;
    }

    private static void showModelPicker(Context context, @Nullable List<String> models, EditText target) {
        if (models == null || models.isEmpty()) {
            Utils.showToastShort(str("morphe_music_lyrics_ai_config_fetch_models_failed"));
            return;
        }
        String[] items = models.toArray(new String[0]);
        CustomDialogListPreference.createListDialog(context,
                str("morphe_music_lyrics_ai_config_fetch_models_success"), items, items,
                target.getText().toString().trim(), index -> {
                    target.setText(items[index]);
                    target.setSelection(items[index].length());
                }).show();
    }

    private static void addTestButton(Context context, LinearLayout section, Runnable onTest) {
        Button testButton = Glyph.PLAY.create(context);
        testButton.setContentDescription(str("morphe_music_lyrics_ai_config_test_connection"));
        testButton.setOnClickListener(v -> onTest.run());
        LinearLayout.LayoutParams params = Glyph.PLAY.params();
        params.topMargin = Dim.dp8;
        params.bottomMargin = Dim.dp4;
        section.addView(testButton, params);
    }
}
