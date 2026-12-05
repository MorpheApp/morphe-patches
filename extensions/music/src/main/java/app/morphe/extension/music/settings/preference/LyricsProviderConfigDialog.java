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
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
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
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Supplier;

import app.morphe.extension.music.patches.lyrics.derive.GeminiClient;
import app.morphe.extension.music.patches.lyrics.derive.OpenAIClient;
import app.morphe.extension.music.patches.lyrics.derive.ProcessingProviders;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.translation.DeepLClient;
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

    static void show(Activity context, String provider, @Nullable StringSetting prompt,
                     @Nullable StringSetting rubyPrompt, Runnable onSaved) {
        final Dialog dialog;
        try {
            dialog = switch (provider) {
                case ProcessingProviders.OPENAI_COMPATIBLE ->
                        compatibleDialog(context, prompt, rubyPrompt, onSaved, onSaved);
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

    static Dialog compatibleDialog(Activity context, @Nullable StringSetting prompt,
                                   @Nullable StringSetting rubyPrompt,
                                   Runnable onSaved, @Nullable Runnable onReset) {
        return compatibleDialog(context, prompt, rubyPrompt,
                "morphe_music_lyrics_ai_config_prompt_label",
                "morphe_music_lyrics_ai_config_ruby_prompt_label",
                onSaved, onReset);
    }

    static Dialog compatibleDialog(Activity context, @Nullable StringSetting prompt,
                                   @Nullable StringSetting secondPrompt,
                                   String promptLabelKey, String secondPromptLabelKey,
                                   Runnable onSaved, @Nullable Runnable onReset) {
        final boolean[] geminiMode = { Settings.LYRICS_AI_GEMINI_MODE.get() };

        // In-memory state per engine so switching modes never loses typed values.
        final String[] openAiToken = { Settings.LYRICS_AI_API_TOKEN.get() };
        final String[] openAiModel = { Settings.LYRICS_AI_MODEL.get() };
        final String[] openAiEffort = { Settings.LYRICS_AI_REASONING_EFFORT.get() };

        final String[] geminiToken = { Settings.LYRICS_AI_GEMINI_API_TOKEN.get() };
        final String[] geminiModel = { Settings.LYRICS_AI_GEMINI_MODEL.get() };
        final String[] geminiEffort = {
                GeminiClient.sanitizeEffort(
                        Settings.LYRICS_AI_GEMINI_REASONING_EFFORT.get(),
                        Settings.LYRICS_AI_GEMINI_MODEL.get())
        };

        final String[][] endpointEfforts = { new String[0] };

        LinearLayout content = createContent(context);

        // OpenAI-only Base URL container
        LinearLayout baseUrlSection = createContent(context);
        final EditText[] urlBox = new EditText[1];

        // Shared visible inputs (values swap dynamically per engine)
        EditText tokenInput = addInput(content,
                "morphe_music_lyrics_ai_config_api_token_label",
                geminiMode[0] ? geminiToken[0] : openAiToken[0], true);

        EditText modelInput = addModelInput(content,
                geminiMode[0] ? geminiModel[0] : openAiModel[0],
                () -> {
                    final String token = tokenInput.getText().toString().trim();
                    if (geminiMode[0]) {
                        return GeminiClient.fetchModels(token);
                    }
                    return urlBox[0] == null ? Collections.emptyList()
                            : OpenAIClient.fetchModels(
                                    urlBox[0].getText().toString().trim(), token);
                });

        // OpenAI-only Extra Headers & Body container
        LinearLayout extraSection = createContent(context);
        EditText extraHeadersInput = addInput(extraSection,
                "morphe_music_lyrics_ai_config_extra_headers_label",
                Settings.LYRICS_AI_EXTRA_HEADERS.get(), false);
        makeMultiLine(extraHeadersInput, 2, 5);
        setHint(extraHeadersInput, "morphe_music_lyrics_ai_config_extra_headers_hint");

        EditText extraBodyInput = addInput(extraSection,
                "morphe_music_lyrics_ai_config_extra_body_label",
                Settings.LYRICS_AI_EXTRA_BODY.get(), false);
        makeMultiLine(extraBodyInput, 2, 5);
        setHint(extraBodyInput, "morphe_music_lyrics_ai_config_extra_body_hint");
        content.addView(extraSection);

        // Build Base URL row inside baseUrlSection and place it at the top of content
        urlBox[0] = addBaseUrlInput(baseUrlSection, Settings.LYRICS_AI_BASE_URL.get(),
                preset -> applyPresetModel(preset, modelInput));
        content.addView(baseUrlSection, 0);
        final EditText urlInput = urlBox[0];

        addTestButton(context, content, () -> {
            final String token = tokenInput.getText().toString().trim();
            final String model = modelInput.getText().toString().trim();
            if (model.isEmpty()) {
                Utils.showToastShort(str("morphe_music_lyrics_ai_config_status_invalid"));
                return;
            }
            if (geminiMode[0]) {
                if (token.isEmpty()) {
                    Utils.showToastShort(str("morphe_music_lyrics_ai_config_status_invalid"));
                    return;
                }
                testGeminiConnection(context, token, model, geminiEffort[0]);
                return;
            }
            final String url = urlInput.getText().toString().trim();
            if (url.isEmpty()) {
                Utils.showToastShort(str("morphe_music_lyrics_ai_config_status_invalid_url"));
                return;
            }
            final String extraHeaders = extraHeadersInput.getText().toString().trim();
            final String extraBody = extraBodyInput.getText().toString().trim();
            testConnection(context, url, token, model, extraHeaders, extraBody, openAiEffort[0]);
        });

        final TextView reasoningValue = addReasoningRow(
                context, content, geminiMode, modelInput,
                openAiEffort, geminiEffort, endpointEfforts);

        // Fetch endpoint-advertised efforts when in OpenAI mode
        Utils.runOnBackgroundThread(() -> {
            final String[] supported = OpenAIClient.fetchReasoningEfforts(
                    Settings.LYRICS_AI_BASE_URL.get(),
                    Settings.LYRICS_AI_API_TOKEN.get(),
                    Settings.LYRICS_AI_MODEL.get());
            endpointEfforts[0] = supported;
        });

        // Auto step-down Extra High if user types/picks a model that does not support it
        modelInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                String typedModel = s.toString().trim();
                if (geminiMode[0]) {
                    if ("xhigh".equalsIgnoreCase(geminiEffort[0])
                            && !GeminiClient.supportsExtraHigh(typedModel)) {
                        geminiEffort[0] = "high";
                        reasoningValue.setText(reasoningEffortLabel("high", true));
                    }
                } else {
                    if ("xhigh".equalsIgnoreCase(openAiEffort[0])
                            && !OpenAIClient.supportsExtraHigh(typedModel, endpointEfforts[0])) {
                        openAiEffort[0] = "high";
                        reasoningValue.setText(reasoningEffortLabel("high", false));
                    }
                }
            }
        });

        final PromptField promptField = addPromptSection(content, prompt, promptLabelKey);
        final PromptField rubyPromptField = addPromptSection(content, secondPrompt, secondPromptLabelKey);

        final Runnable applyModeUi = () -> {
            boolean isGemini = geminiMode[0];
            baseUrlSection.setVisibility(isGemini ? View.GONE : View.VISIBLE);
            extraSection.setVisibility(isGemini ? View.GONE : View.VISIBLE);
            tokenInput.setText(isGemini ? geminiToken[0] : openAiToken[0]);
            modelInput.setText(isGemini ? geminiModel[0] : openAiModel[0]);
            reasoningValue.setText(isGemini
                    ? reasoningEffortLabel(geminiEffort[0], true)
                    : reasoningEffortLabel(openAiEffort[0], false));
        };

        baseUrlSection.setVisibility(geminiMode[0] ? View.GONE : View.VISIBLE);
        extraSection.setVisibility(geminiMode[0] ? View.GONE : View.VISIBLE);

        final CustomDialog customDialog = createCustomDialog(context,
                modeTitle(geminiMode[0]),
                content,
                () -> {
                    // Snapshot active inputs before saving both engines
                    if (geminiMode[0]) {
                        geminiToken[0] = tokenInput.getText().toString().trim();
                        geminiModel[0] = GeminiClient.normalizeModel(modelInput.getText().toString());
                        geminiEffort[0] = GeminiClient.sanitizeEffort(geminiEffort[0], geminiModel[0]);
                    } else {
                        openAiToken[0] = tokenInput.getText().toString().trim();
                        openAiModel[0] = modelInput.getText().toString().trim();
                    }

                    Settings.LYRICS_AI_GEMINI_MODE.save(geminiMode[0]);
                    Settings.LYRICS_AI_GEMINI_API_TOKEN.save(geminiToken[0]);
                    Settings.LYRICS_AI_GEMINI_MODEL.save(
                            geminiModel[0].isEmpty() ? GeminiClient.DEFAULT_MODEL : geminiModel[0]);
                    Settings.LYRICS_AI_GEMINI_REASONING_EFFORT.save(geminiEffort[0]);

                    Settings.LYRICS_AI_EXTRA_BODY.save(extraBodyInput.getText().toString().trim());
                    Settings.LYRICS_AI_EXTRA_HEADERS.save(extraHeadersInput.getText().toString().trim());
                    Settings.LYRICS_AI_BASE_URL.save(urlInput.getText().toString().trim());
                    Settings.LYRICS_AI_API_TOKEN.save(openAiToken[0]);
                    Settings.LYRICS_AI_MODEL.save(openAiModel[0]);
                    Settings.LYRICS_AI_REASONING_EFFORT.save(openAiEffort[0]);

                    promptField.save();
                    rubyPromptField.save();
                    onSaved.run();
                },
                () -> {
                    if (geminiMode[0]) {
                        Settings.LYRICS_AI_GEMINI_API_TOKEN.resetToDefault();
                        Settings.LYRICS_AI_GEMINI_MODEL.resetToDefault();
                        Settings.LYRICS_AI_GEMINI_REASONING_EFFORT.resetToDefault();
                    } else {
                        Settings.LYRICS_AI_BASE_URL.resetToDefault();
                        Settings.LYRICS_AI_API_TOKEN.resetToDefault();
                        Settings.LYRICS_AI_MODEL.resetToDefault();
                        Settings.LYRICS_AI_REASONING_EFFORT.resetToDefault();
                        Settings.LYRICS_AI_EXTRA_BODY.resetToDefault();
                        Settings.LYRICS_AI_EXTRA_HEADERS.resetToDefault();
                    }
                    promptField.reset();
                    rubyPromptField.reset();
                    if (onReset != null) {
                        onReset.run();
                    }
                },
                () -> !geminiMode[0] && !OpenAIClient.isValidExtraBody(
                        extraBodyInput.getText().toString().trim()),
                () -> !geminiMode[0] && !OpenAIClient.isValidExtraHeaders(
                        extraHeadersInput.getText().toString().trim()),
                () -> {
                    if (geminiMode[0]) {
                        return false;
                    }
                    final String baseUrl = urlInput.getText().toString().trim();
                    return !baseUrl.isEmpty()
                            && !baseUrl.startsWith("http://")
                            && !baseUrl.startsWith("https://");
                });

        // Make top header title clickable to switch between OpenAI Compatible and Gemini Default
        final TextView titleView = customDialog.getTitleView();
        if (titleView != null) {
            titleView.setPadding(Dim.dp8, Dim.dp4, Dim.dp8, Dim.dp4);
            titleView.setOnClickListener(v -> {
                final String[] labels = {
                        ProcessingProviders.OPENAI_COMPATIBLE_LABEL,
                        GeminiClient.LABEL
                };
                final String[] values = { "openai", "gemini" };
                CustomDialogListPreference.createListDialog(context,
                        "Select AI Engine",
                        labels, values,
                        geminiMode[0] ? "gemini" : "openai",
                        index -> {
                            boolean nextGemini = index == 1;
                            if (nextGemini == geminiMode[0]) {
                                return;
                            }
                            // Save current typed inputs into previous engine's memory slot
                            if (geminiMode[0]) {
                                geminiToken[0] = tokenInput.getText().toString().trim();
                                geminiModel[0] = modelInput.getText().toString().trim();
                            } else {
                                openAiToken[0] = tokenInput.getText().toString().trim();
                                openAiModel[0] = modelInput.getText().toString().trim();
                            }
                            geminiMode[0] = nextGemini;
                            titleView.setText(modeTitle(nextGemini));
                            applyModeUi.run();
                        }).show();
            });
        }

        return customDialog.getDialog();
    }

    private static String modeTitle(boolean geminiMode) {
        return (geminiMode ? GeminiClient.LABEL : ProcessingProviders.OPENAI_COMPATIBLE_LABEL) + " ▾";
    }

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
        return createCustomDialog(context, title, content, save, reset, validators).getDialog();
    }

    private static CustomDialog createCustomDialog(Activity context, String title, LinearLayout content,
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

        final ScrollView scrollView = new ScrollView(context);
        scrollView.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f);
        scrollParams.bottomMargin = Dim.dp12;
        customDialog.addContent(scrollView, scrollParams);
        return customDialog;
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
            showTestResult(context, ProcessingProviders.OPENAI_COMPATIBLE_LABEL, model, error);
        });
    }

    private static void testGeminiConnection(Activity context, String token,
                                             String model, String effort) {
        Utils.showToastShort(str("morphe_music_lyrics_ai_config_status_validating"));
        Utils.runOnBackgroundThread(() -> {
            final String error = GeminiClient.validationError(token, model, effort);
            showTestResult(context, GeminiClient.LABEL, GeminiClient.normalizeModel(model), error);
        });
    }

    private static void showTestResult(Activity context, String label,
                                       String model, @Nullable String error) {
        Utils.runOnMainThread(() -> {
            if (error == null) {
                Utils.showToastShort(str("morphe_music_lyrics_ai_config_status_connected",
                        label, model));
                return;
            }
            try {
                new CustomDialog.Builder(context)
                        .setTitle(label)
                        .setMessage(str("morphe_music_lyrics_ai_config_status_failed_reason", error))
                        .setOkButton()
                        .show();
            } catch (WindowManager.BadTokenException ex) {
                Logger.printException(() -> "Could not show the connection test result", ex);
            }
        });
    }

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
            CustomDialogListPreference.createListDialog(context,
                    str("morphe_music_lyrics_ai_config_base_url_presets_title"),
                    labels, labels, null, index -> {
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
        section.addView(createLabel(context, "morphe_music_lyrics_ai_config_base_url_label"));
        section.addView(row);
        return input;
    }

    /**
     * Always-visible Reasoning Effort selector for both engines.
     * Extra High is greyed out and non-clickable for models that do not support it.
     */
    private static TextView addReasoningRow(Activity activity, LinearLayout section,
                                            boolean[] geminiMode, EditText modelInput,
                                            String[] openAiEffort, String[] geminiEffort,
                                            String[][] endpointEfforts) {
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
        row.addView(label, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView value = new TextView(context);
        value.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        value.setTextColor((0xAA << 24) | (fg & 0x00FFFFFF));
        value.setText(geminiMode[0]
                ? reasoningEffortLabel(geminiEffort[0], true)
                : reasoningEffortLabel(openAiEffort[0], false));
        row.addView(value, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = Dim.dp16;
        section.addView(row, params);

        row.setOnClickListener(v -> showReasoningPickerDialog(
                activity, geminiMode[0], modelInput.getText().toString().trim(),
                geminiMode[0] ? geminiEffort[0] : openAiEffort[0],
                endpointEfforts[0],
                chosen -> {
                    if (geminiMode[0]) {
                        geminiEffort[0] = chosen;
                        value.setText(reasoningEffortLabel(chosen, true));
                    } else {
                        openAiEffort[0] = chosen;
                        value.setText(reasoningEffortLabel(chosen, false));
                    }
                }));

        return value;
    }

    private static void showReasoningPickerDialog(Activity context, boolean isGemini,
                                                String currentModel, String currentEffort,
                                                String[] endpointEfforts,
                                                Consumer<String> onSelected) {
        final String[] values = isGemini
                ? GeminiClient.REASONING_EFFORTS
                : new String[]{"", "low", "medium", "high", "xhigh"};
        final boolean extraHighSupported = isGemini
                ? GeminiClient.supportsExtraHigh(currentModel)
                : OpenAIClient.supportsExtraHigh(currentModel, endpointEfforts);

        final int fg = ThemeUtils.getAppForegroundColor();
        LinearLayout list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);

        final CustomDialog[] pickerRef = new CustomDialog[1];
        for (String val : values) {
            final boolean isXHigh = "xhigh".equals(val);
            final boolean enabled = !isXHigh || extraHighSupported;
            final boolean selected = val.equalsIgnoreCase(currentEffort == null ? "" : currentEffort);

            LinearLayout itemRow = new LinearLayout(context);
            itemRow.setOrientation(LinearLayout.HORIZONTAL);
            itemRow.setGravity(Gravity.CENTER_VERTICAL);
            itemRow.setPadding(Dim.dp12, Dim.dp12, Dim.dp12, Dim.dp12);

            TextView title = new TextView(context);
            title.setText(reasoningEffortLabel(val, isGemini));
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            title.setTextColor(fg);
            if (!enabled) {
                title.setAlpha(0.38f);
            }
            itemRow.addView(title, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView badge = new TextView(context);
            badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            badge.setTextColor(fg);
            if (!enabled) {
                badge.setText("Unavailable");
                badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                badge.setAlpha(0.38f);
            } else if (selected) {
                badge.setText("✓");
            }
            itemRow.addView(badge, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            itemRow.setEnabled(enabled);
            itemRow.setClickable(enabled);
            if (enabled) {
                itemRow.setOnClickListener(v -> {
                    onSelected.accept(val);
                    if (pickerRef[0] != null) {
                        pickerRef[0].dismiss();
                    }
                });
            }
            list.addView(itemRow);
        }

        pickerRef[0] = new CustomDialog.Builder(context)
                .setTitle(str("morphe_music_lyrics_ai_config_reasoning_effort"))
                .addContent(list)
                .setCancelButton()
                .show();
    }

    private static String reasoningEffortLabel(@Nullable String effort, boolean isGemini) {
        if (isGemini) {
            return GeminiClient.effortLabel(effort);
        }
        if (effort == null || effort.trim().isEmpty()) {
            return str("morphe_music_lyrics_ai_config_reasoning_effort_default");
        }
        if ("xhigh".equalsIgnoreCase(effort.trim())) {
            return "Extra High";
        }
        String e = effort.trim().toLowerCase(Locale.ROOT);
        return Character.toUpperCase(e.charAt(0)) + e.substring(1);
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

    private enum Glyph {
        PLAY('▶', 11),
        DOWN('▾', 13);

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

    static void setHint(EditText input, String hintKey) {
        input.setHint(str(hintKey));
        input.setHintTextColor((0x99 << 24) | (ThemeUtils.getAppForegroundColor() & 0x00FFFFFF));
    }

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
