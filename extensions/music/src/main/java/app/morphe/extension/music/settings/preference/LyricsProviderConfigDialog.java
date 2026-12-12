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
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Supplier;

import app.morphe.extension.music.patches.lyrics.derive.AiProtocol;
import app.morphe.extension.music.patches.lyrics.derive.AiProtocolDetector;
import app.morphe.extension.music.patches.lyrics.derive.LyricsAiEndpointConfig;
import app.morphe.extension.music.patches.lyrics.derive.LyricsAiEndpointConfig.Endpoint;
import app.morphe.extension.music.patches.lyrics.derive.LyricsAiEndpointConfig.Feature;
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
    static void show(Activity context, String provider, Feature feature,
                     @Nullable StringSetting prompt, @Nullable StringSetting rubyPrompt,
                     Runnable onSaved) {
        final Dialog dialog;
        try {
            dialog = switch (provider) {
                case ProcessingProviders.OPENAI_COMPATIBLE ->
                        compatibleDialog(context, feature, prompt, rubyPrompt, onSaved, onSaved);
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
    static void validate(String provider, Feature feature, Consumer<Boolean> callback) {
        try {
            VALIDATION.execute(() -> {
                boolean valid = false;
                try {
                    switch (provider) {
                        case ProcessingProviders.OPENAI_COMPATIBLE -> valid = OpenAIClient.validateConfig(
                                LyricsAiEndpointConfig.effective(feature));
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
    static Dialog compatibleDialog(Activity context, Feature feature,
                                   @Nullable StringSetting prompt,
                                   @Nullable StringSetting rubyPrompt,
                                   Runnable onSaved, @Nullable Runnable onReset) {
        return compatibleDialog(context, feature, prompt, rubyPrompt,
                "morphe_music_lyrics_ai_config_prompt_label",
                "morphe_music_lyrics_ai_config_ruby_prompt_label",
                onSaved, onReset);
    }

    /** Endpoint config dialog with caller-supplied prompt labels. */
    static Dialog compatibleDialog(Activity context, Feature feature,
                                   @Nullable StringSetting prompt,
                                   @Nullable StringSetting secondPrompt,
                                   String promptLabelKey, String secondPromptLabelKey,
                                   Runnable onSaved, @Nullable Runnable onReset) {
        final Endpoint config = LyricsAiEndpointConfig.effective(feature);
        final AiProtocol[] protocol = {config.protocol() == null
                ? AiProtocol.OPENAI_COMPATIBLE : config.protocol()};
        final String[] effort = {config.reasoningEffort()};
        // A successful Test already probed the endpoint. Remember that result so Save does not
        // probe a second time and fail on a transient network error after the user saw it work.
        final Endpoint[] testedEndpoint = {null};
        final AiProtocol[] testedProtocol = {null};
        LinearLayout content = createContent(context);

        // No protocol selector; protocol is hidden state updated by URL + probe detection.
        // The URL row is added last so presets can fill boxes above it.
        EditText tokenInput = addInput(content,
                "morphe_music_lyrics_ai_config_api_token_label",
                config.apiToken(), true);
        final EditText[] urlBox = new EditText[1];
        final EditText[] modelBox = new EditText[1];
        final View[] extraHeadersRow = new View[1];
        final View[] extraBodyRow = new View[1];
        final EditText[] extraHeadersBox = new EditText[1];
        final EditText[] extraBodyBox = new EditText[1];
        final Dialog[] dialogBox = new Dialog[1];
        modelBox[0] = addModelInput(content, config.model(),
                () -> urlBox[0] == null ? Collections.emptyList()
                        : OpenAIClient.fetchModels(new Endpoint(
                                urlBox[0].getText().toString().trim(),
                                tokenInput.getText().toString().trim(),
                                modelBox[0].getText().toString().trim(),
                                extraHeadersBox[0] == null ? "" : extraHeadersBox[0].getText().toString().trim(),
                                extraBodyBox[0] == null ? "" : extraBodyBox[0].getText().toString().trim(),
                                effort[0],
                                protocol[0])));
        final EditText modelInput = modelBox[0];

        // Generic OpenAI-style extra headers/body are hidden and not applied for native protocols.
        final EditText extraHeadersInput = addConditionalMultiLineInput(content,
                "morphe_music_lyrics_ai_config_extra_headers_label",
                config.extraHeaders(),
                "morphe_music_lyrics_ai_config_extra_headers_hint",
                extraHeadersRow, extraHeadersBox, 0);
        final EditText extraBodyInput = addConditionalMultiLineInput(content,
                "morphe_music_lyrics_ai_config_extra_body_label",
                config.extraBody(),
                "morphe_music_lyrics_ai_config_extra_body_hint",
                extraBodyRow, extraBodyBox, 0);

        urlBox[0] = addBaseUrlInput(content, config.baseUrl(),
                preset -> {
                    applyPresetModel(preset, modelInput);
                    if (preset.protocol() != null) {
                        applyProtocol(preset.protocol(), protocol, urlBox[0], modelInput,
                                extraHeadersRow, extraBodyRow, dialogBox[0], false);
                    }
                });
        final EditText urlInput = urlBox[0];

        final Runnable[] refreshEffortBox = {() -> {}};

        // Immediate UI switch when an explicit native OpenAI/Gemini/Claude URL is entered.
        urlInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                AiProtocol detected = AiProtocolDetector.detectFromUrl(s.toString());
                if (detected != null && detected != protocol[0]) {
                    applyProtocol(detected, protocol, urlInput, modelInput,
                            extraHeadersRow, extraBodyRow, dialogBox[0], false);
                    refreshEffortBox[0].run();
                }
            }
        });

        applyProtocol(protocol[0], protocol, urlInput, modelInput,
                extraHeadersRow, extraBodyRow, null, false);

        addTestButton(context, content, () -> {
            if (urlInput.getText().toString().trim().isEmpty()) {
                Utils.showToastShort(str("morphe_music_lyrics_ai_config_status_invalid_url"));
                return;
            }
            if (modelInput.getText().toString().trim().isEmpty()) {
                Utils.showToastShort(str("morphe_music_lyrics_ai_config_status_invalid"));
                return;
            }
            // Tests what is typed, then auto-detects protocol and updates UI.
            final Endpoint tested = typedEndpoint(
                    urlInput, tokenInput, modelInput, extraHeadersInput, extraBodyInput,
                    effort[0], protocol[0]);
            testConnection(context, tested, result -> {
                if (result.error() == null) {
                    testedEndpoint[0] = tested;
                    testedProtocol[0] = result.protocol();
                    applyProtocol(result.protocol(), protocol, urlInput, modelInput,
                            extraHeadersRow, extraBodyRow, dialogBox[0], false);
                    refreshEffortBox[0].run();
                }
            });
        });

        refreshEffortBox[0] = addReasoningRow(content, typedEndpoint(
                urlInput, tokenInput, modelInput, extraHeadersInput, extraBodyInput,
                effort[0], protocol[0]), effort);
        final Runnable refreshEffort = refreshEffortBox[0];
        final PromptField promptField = addPromptSection(content, prompt, promptLabelKey);
        final PromptField rubyPromptField = addPromptSection(content, secondPrompt, secondPromptLabelKey);

        dialogBox[0] = createDialog(context,
                protocol[0].label,
                content,
                () -> {
                    final Endpoint typed = typedEndpoint(
                            urlInput, tokenInput, modelInput, extraHeadersInput, extraBodyInput,
                            effort[0], protocol[0]);
                    saveAfterDetection(context, feature, typed, protocol,
                            urlInput, modelInput, extraHeadersRow, extraBodyRow, dialogBox[0],
                            refreshEffort, () -> {
                                promptField.save();
                                rubyPromptField.save();
                                onSaved.run();
                            }, false, testedEndpoint[0], testedProtocol[0]);
                },
                () -> {
                    final Endpoint typed = typedEndpoint(
                            urlInput, tokenInput, modelInput, extraHeadersInput, extraBodyInput,
                            effort[0], protocol[0]);
                    saveAfterDetection(context, feature, typed, protocol,
                            urlInput, modelInput, extraHeadersRow, extraBodyRow, dialogBox[0],
                            refreshEffort, () -> {
                                Utils.showToastShort(str("morphe_music_lyrics_ai_config_toast_slot_saved",
                                        featureLabel(feature)));
                                onSaved.run();
                            }, true, testedEndpoint[0], testedProtocol[0]);
                },
                () -> {
                    LyricsAiEndpointConfig.clear(feature);
                    Settings.LYRICS_AI_BASE_URL.resetToDefault();
                    Settings.LYRICS_AI_API_TOKEN.resetToDefault();
                    Settings.LYRICS_AI_MODEL.resetToDefault();
                    Settings.LYRICS_AI_REASONING_EFFORT.resetToDefault();
                    Settings.LYRICS_AI_EXTRA_BODY.resetToDefault();
                    Settings.LYRICS_AI_EXTRA_HEADERS.resetToDefault();
                    Settings.LYRICS_AI_PROTOCOL.resetToDefault();
                    protocol[0] = AiProtocol.OPENAI_COMPATIBLE;
                    applyProtocol(protocol[0], protocol, urlInput, modelInput,
                            extraHeadersRow, extraBodyRow, dialogBox[0], true);
                    effort[0] = "";
                    refreshEffort.run();
                    promptField.reset();
                    rubyPromptField.reset();
                    if (onReset != null) {
                        onReset.run();
                    }
                },
                () -> protocol[0].supportsExtraBody && !OpenAIClient.isValidExtraBody(
                        extraBodyInput.getText().toString().trim()),
                () -> protocol[0].supportsExtraHeaders && !OpenAIClient.isValidExtraHeaders(
                        extraHeadersInput.getText().toString().trim()),
                () -> {
                    final String baseUrl = urlInput.getText().toString().trim();
                    return !baseUrl.isEmpty()
                            && !baseUrl.startsWith("http://")
                            && !baseUrl.startsWith("https://");
                });
        return dialogBox[0];
    }

    private static void saveAfterDetection(Activity context,
                                           Feature feature,
                                           Endpoint typed,
                                           AiProtocol[] protocol,
                                           EditText urlInput,
                                           EditText modelInput,
                                           View[] extraHeadersRow,
                                           View[] extraBodyRow,
                                           @Nullable Dialog dialog,
                                           Runnable refreshEffort,
                                           Runnable onSaved,
                                           boolean saveToSlot,
                                           @Nullable Endpoint testedEndpoint,
                                           @Nullable AiProtocol testedProtocol) {
        Utils.runOnBackgroundThread(() -> {
            final AiProtocolDetector.ValidationResult result;
            if (testedEndpoint != null && testedProtocol != null
                    && sameEndpointForDetection(typed, testedEndpoint)) {
                // Test already succeeded on these exact values. Reuse its verdict instead of
                // probing again, so a transient failure cannot block a save the user just saw work.
                result = AiProtocolDetector.ValidationResult.success(
                        testedProtocol, true, AiProtocolDetector.Confidence.HIGH,
                        "reused successful test");
            } else {
                result = OpenAIClient.validateAndDetect(typed);
            }
            Utils.runOnMainThread(() -> {
                if (result.error() != null) {
                    showConnectionFailure(context, result.error());
                    return;
                }

                applyProtocol(result.protocol(), protocol, urlInput, modelInput,
                        extraHeadersRow, extraBodyRow, dialog, false);
                Endpoint finalEndpoint = typed.withProtocol(result.protocol());

                if (saveToSlot) {
                    LyricsAiEndpointConfig.save(feature, finalEndpoint);
                } else if (LyricsAiEndpointConfig.saved(feature) != null) {
                    LyricsAiEndpointConfig.save(feature, finalEndpoint);
                } else {
                    Settings.LYRICS_AI_EXTRA_BODY.save(finalEndpoint.extraBody());
                    Settings.LYRICS_AI_EXTRA_HEADERS.save(finalEndpoint.extraHeaders());
                    Settings.LYRICS_AI_BASE_URL.save(finalEndpoint.baseUrl());
                    Settings.LYRICS_AI_API_TOKEN.save(finalEndpoint.apiToken());
                    Settings.LYRICS_AI_MODEL.save(finalEndpoint.model());
                    Settings.LYRICS_AI_REASONING_EFFORT.save(finalEndpoint.reasoningEffort());
                    Settings.LYRICS_AI_PROTOCOL.save(finalEndpoint.protocol().persistedId);
                }

                refreshEffort.run();
                onSaved.run();
            });
        });
    }

    private static Endpoint typedEndpoint(EditText urlInput, EditText tokenInput, EditText modelInput,
                                          EditText extraHeadersInput, EditText extraBodyInput,
                                          String effort, AiProtocol protocol) {
        return new Endpoint(
                urlInput.getText().toString().trim(),
                tokenInput.getText().toString().trim(),
                modelInput.getText().toString().trim(),
                extraHeadersInput.getText().toString().trim(),
                extraBodyInput.getText().toString().trim(),
                effort,
                protocol == null ? AiProtocol.OPENAI_COMPATIBLE : protocol);
    }

    /** Whether two endpoints would be probed identically. Extra header/body text is included too,
     *  so editing anything after a successful Test makes the next Save probe again. */
    private static boolean sameEndpointForDetection(Endpoint a, Endpoint b) {
        return a.baseUrl().equals(b.baseUrl())
                && a.apiToken().equals(b.apiToken())
                && a.model().equals(b.model())
                && a.extraHeaders().equals(b.extraHeaders())
                && a.extraBody().equals(b.extraBody())
                && (a.reasoningEffort() == null ? b.reasoningEffort() == null
                        : a.reasoningEffort().equals(b.reasoningEffort()));
        // Protocol is intentionally ignored: detection may change it, and that new value is
        // exactly what the successful Test found.
    }

    private static void applyProtocol(AiProtocol newProtocol,
                                      AiProtocol[] protocol,
                                      EditText urlInput,
                                      EditText modelInput,
                                      View[] extraHeadersRow,
                                      View[] extraBodyRow,
                                      @Nullable Dialog dialog,
                                      boolean updateFields) {
        final AiProtocol previous = protocol[0];
        protocol[0] = newProtocol == null ? AiProtocol.OPENAI_COMPATIBLE : newProtocol;

        if (updateFields) {
            final String currentBaseUrl = urlInput.getText().toString().trim();
            final String currentModel = modelInput.getText().toString().trim();
            if (currentBaseUrl.isEmpty()
                    || previous != null && currentBaseUrl.equals(previous.defaultBaseUrl)) {
                urlInput.setText(protocol[0].defaultBaseUrl);
            }
            if (currentModel.isEmpty()
                    || previous != null && currentModel.equals(previous.defaultModel)) {
                modelInput.setText(protocol[0].defaultModel);
            }
        }

        setVisible(extraHeadersRow, protocol[0].supportsExtraHeaders);
        setVisible(extraBodyRow, protocol[0].supportsExtraBody);
        if (dialog != null) {
            dialog.setTitle(protocol[0].label);
        }
    }

    private static void setVisible(View[] row, boolean visible) {
        if (row != null && row[0] != null) {
            row[0].setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    private static EditText addConditionalMultiLineInput(LinearLayout section,
                                                         String labelKey,
                                                         String value,
                                                         String hintKey,
                                                         View[] rowBox,
                                                         EditText[] inputBox,
                                                         int index) {
        final Context context = section.getContext();
        final LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.VERTICAL);
        row.addView(createLabel(context, labelKey));
        final EditText input = ThemedInput.create(context);
        input.setText(value);
        makeMultiLine(input, 2, 5);
        setHint(input, hintKey);
        row.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        section.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        rowBox[index] = row;
        inputBox[index] = input;
        return input;
    }

    private static String featureLabel(Feature feature) {
        return switch (feature) {
            case TRANSLATION -> str("morphe_music_lyrics_translation_provider_title");
            case ROMANIZATION -> str("morphe_music_lyrics_romanization_provider_title");
            case SECTION -> str("morphe_music_lyrics_use_ai_section_title");
            case SHARE -> str("morphe_music_lyrics_share_use_ai_title");
        };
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
                null,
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
                               Runnable save, @Nullable Runnable saveToSlot, Runnable reset,
                               @Nullable Validator... validators) {
        final CustomDialog customDialog = new CustomDialog.Builder(context)
                .setTitle(title)
                .setOkButton(str("morphe_settings_save"))
                .setNeutralButton(str("morphe_settings_reset"), () -> {
                    reset.run();
                    Utils.showToastShort(str("morphe_music_lyrics_ai_config_toast_reset"));
                })
                .build();

        final Dialog dialog = customDialog.getDialog();
        final Button ok = Objects.requireNonNull(customDialog.getOkButton());
        ok.setOnClickListener(v -> {
            if (hasInvalidInput(validators)) {
                return;
            }
            save.run();
            Utils.showToastShort(str("morphe_music_lyrics_ai_config_toast_saved"));
        });
        if (saveToSlot != null) {
            ok.setOnLongClickListener(v -> {
                if (hasInvalidInput(validators)) {
                    return true;
                }
                saveToSlot.run();
                return true;
            });
        }
        final ScrollView scrollView = new ScrollView(context);
        scrollView.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f);
        scrollParams.bottomMargin = Dim.dp12;
        customDialog.addContent(scrollView, scrollParams);
        return dialog;
    }

    private static boolean hasInvalidInput(@Nullable Validator... validators) {
        if (validators == null) {
            return false;
        }
        for (Validator validator : validators) {
            if (validator.invalid()) {
                Utils.showToastShort(str("morphe_music_lyrics_ai_config_status_invalid"));
                return true;
            }
        }
        return false;
    }

    static LinearLayout createContent(Context context) {
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        return content;
    }

    private static void testConnection(Activity context, Endpoint config,
                                       Consumer<AiProtocolDetector.ValidationResult> onDetected) {
        Utils.showToastShort(str("morphe_music_lyrics_ai_config_status_validating"));
        Utils.runOnBackgroundThread(() -> {
            final AiProtocolDetector.ValidationResult result = OpenAIClient.validateAndDetect(config);
            Utils.runOnMainThread(() -> {
                onDetected.accept(result);
                if (result.error() == null) {
                    Utils.showToastShort(str("morphe_music_lyrics_ai_config_status_connected",
                            result.protocol().label, config.model()));
                    return;
                }
                showConnectionFailure(context, result.error());
            });
        });
    }

    private static void showConnectionFailure(Activity context, String error) {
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
            // Picking a preset fills its URL and model, and applies its protocol.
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
     */
    private static Runnable addReasoningRow(LinearLayout section, Endpoint config, String[] effort) {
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
        value.setText(reasoningEffortLabel(effort[0]));
        row.addView(value, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = Dim.dp16;
        section.addView(row, params);

        // Common levels are offered until the endpoint names the ones it takes.
        final String[][] options = {COMMON_REASONING_EFFORTS};
        row.setOnClickListener(v -> {
            final String[] levels = options[0];
            final CharSequence[] labels = new CharSequence[levels.length];
            for (int i = 0; i < levels.length; i++) {
                labels[i] = reasoningEffortLabel(levels[i]);
            }
            CustomDialogListPreference.createListDialog(context,
                    str("morphe_music_lyrics_ai_config_reasoning_effort"), labels, levels,
                    effort[0], index -> {
                        effort[0] = levels[index];
                        value.setText(labels[index]);
                    }).show();
        });

        Utils.runOnBackgroundThread(() -> {
            final String[] supported = OpenAIClient.fetchReasoningEfforts(config);
            if (supported.length == 0) {
                return;
            }
            final String[] listed = new String[supported.length + 1];
            listed[0] = "";
            System.arraycopy(supported, 0, listed, 1, supported.length);
            Utils.runOnMainThread(() -> options[0] = listed);
        });
        return () -> value.setText(reasoningEffortLabel(effort[0]));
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
