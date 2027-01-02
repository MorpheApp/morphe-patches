/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/1685
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.voiceovertranslation;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.shared.settings.preference.CustomDialogListPreference.ID_MORPHE_ITEM_TEXT;
import static app.morphe.extension.shared.settings.preference.CustomDialogListPreference.addItemSummary;
import static app.morphe.extension.shared.settings.preference.CustomDialogListPreference.createCheckedListItem;
import static app.morphe.extension.shared.settings.preference.CustomDialogListPreference.setItemChecked;
import static app.morphe.extension.youtube.patches.voiceovertranslation.TranscriptTranslator.TRANSLATION_SERVICE_GOOGLE;
import static app.morphe.extension.youtube.patches.voiceovertranslation.TranscriptTranslator.TRANSLATION_SERVICE_MY_MEMORY;
import static app.morphe.extension.youtube.patches.voiceovertranslation.TranscriptTranslator.TRANSLATION_SERVICE_OPENROUTER;
import static app.morphe.extension.youtube.patches.voiceovertranslation.VoiceOverTranslationPatch.TTS_ENGINE_SYSTEM;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.drawable.RippleDrawable;
import android.util.Pair;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PipDismissHelper;
import app.morphe.extension.youtube.yandex.YandexAccount;
import app.morphe.extension.youtube.yandex.YandexSignIn;
import app.morphe.extension.youtube.yandex.YandexVoice;

/**
 * Builds the VOT bottom-sheet UI shown from the player overlay button: caption language,
 * translation service, TTS engine/voice, plus sliders for volumes and speech rate cap.
 * Sub-pickers (language, voice, service) slide up over this sheet as separate dialogs.
 */
@SuppressWarnings("unused")
public final class VOTBottomSheet {

    private static final long YANDEX_STATUS_UPDATE_MILLISECONDS = 500;

    private static final int DRAWABLE_CHEVRON_RIGHT = ResourceUtils.getIdentifier(
            ResourceType.DRAWABLE, "yt_outline_chevron_right_black_18");
    private static final int DRAWABLE_CHEVRON_RIGHT_BOLD = ResourceUtils.getIdentifier(
            ResourceType.DRAWABLE, "yt_outline_experimental_chevron_right_vd_theme_18");
    private static final int DRAWABLE_SPEAKER = ResourceUtils.getIdentifier(
            ResourceType.DRAWABLE, "yt_outline_speaker_vd_theme_24");
    private static final int DRAWABLE_SPEAKER_BOLD = ResourceUtils.getIdentifier(
            ResourceType.DRAWABLE, "yt_outline_experimental_speaker_vd_theme_24");

    public static void show(Context context) {
        VoiceOverTranslationPatch.ensureTts();

        SheetBottomDialog.SlideDialog[] mainRef = {null};

        LinearLayout engineRow = makeValueRow(context, str("morphe_vot_tts_voice_type"));
        engineRow.setOnClickListener(v -> showEnginePicker(context, mainRef[0]));
        EdgeTtsVoiceRepository.load(context, () -> refreshEngineRow(engineRow));
        refreshEngineRow(engineRow);

        LinearLayout translationRow = makeValueRow(context, str("morphe_vot_translation_service_title"));
        String service = str("morphe_vot_service_" + Settings.VOT_TRANSLATION_SERVICE.get());
        final boolean yandex = YandexVoiceOver.isSelected();
        if (yandex) {
            service = str("morphe_vot_yandex_and_fallback", service);
        }
        ((TextView) translationRow.getTag()).setText(service);
        translationRow.setOnClickListener(v -> showTranslationServicePicker(context, mainRef[0]));

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        if (yandex && YandexVoiceOver.getPhase() != YandexVoiceOver.Phase.OFF) {
            content.addView(createYandexStatus(context));
            content.addView(SheetBottomDialog.createDivider(context));
        }
        if (yandex) {
            content.addView(createLanguageRow(context, "morphe_vot_source_language",
                    Settings.VOT_YANDEX_SOURCE_LANGUAGE, mainRef));
        }
        content.addView(createLanguageRow(context, "morphe_translation_language_title",
                Settings.VOT_CAPTION_LANGUAGE, mainRef));
        content.addView(engineRow);
        // Without a fallback voice Yandex is the only provider.
        if (!yandex || Settings.VOT_YANDEX_FALLBACK.get()) {
            content.addView(translationRow);
        }
        content.addView(SheetBottomDialog.createDivider(context));
        content.addView(SheetBottomDialog.createSliderRow(context,
                str("morphe_vot_original_audio_volume_title"),
                Settings.VOT_ORIGINAL_AUDIO_VOLUME,
                value -> {
                    Settings.VOT_ORIGINAL_AUDIO_VOLUME.save(value);
                    VoiceOverTranslationPatch.updateOriginalAudioMultiplier();
                }));
        content.addView(SheetBottomDialog.createSliderRow(context,
                str("morphe_vot_translation_volume_title"),
                Settings.VOT_TRANSLATION_VOLUME,
                value -> {
                    Settings.VOT_TRANSLATION_VOLUME.save(value);
                    VoiceOverTranslationPatch.updatePlaybackVolume();
                }));
        if (!yandex) {
            content.addView(SheetBottomDialog.createSliderRow(context,
                    str("morphe_vot_max_speech_rate_title"),
                    Settings.VOT_MAX_SPEECH_RATE,
                    Settings.VOT_MAX_SPEECH_RATE::save));
        }

        LinearLayout root = SheetBottomDialog.createMainLayout(context, str("morphe_vot_screen_title"));
        SheetBottomDialog.addScrollableContent(root, content);
        SheetBottomDialog.SlideDialog dialog = SheetBottomDialog.createSlideDialog(context, root);
        mainRef[0] = dialog;
        PipDismissHelper.dismissOnPip(dialog);
        dialog.show();
    }

    /**
     * @param setting Has the entries of its preference. The first entry is the default.
     */
    private static View createLanguageRow(Context context, String titleKey, StringSetting setting,
                                          SheetBottomDialog.SlideDialog[] mainRef) {
        String[] langEntries = ResourceUtils.getStringArray(ResourceUtils
                .getIdentifierOrThrow(ResourceType.ARRAY, setting.key + "_entries"));
        String[] langValues = ResourceUtils.getStringArray(ResourceUtils
                .getIdentifierOrThrow(ResourceType.ARRAY, setting.key + "_entry_values"));

        if (langEntries.length > 1) {
            List<Pair<String, String>> list = new ArrayList<>();
            for (int i = 1; i < langEntries.length; i++) {
                list.add(new Pair<>(langEntries[i], langValues[i]));
            }
            list.sort((p1, p2) -> p1.first.compareToIgnoreCase(p2.first));
            for (int i = 1; i < langEntries.length; i++) {
                langEntries[i] = list.get(i - 1).first;
                langValues[i] = list.get(i - 1).second;
            }
        }

        LinearLayout row = makeValueRow(context, str(titleKey));
        ((TextView) row.getTag()).setText(getLangDisplayName(setting.get(), langEntries, langValues));
        row.setOnClickListener(v -> showLanguagePicker(
                context, titleKey, setting, langEntries, langValues, mainRef[0]));
        return row;
    }

    private static View createYandexStatus(Context context) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(Dim.dp48);
        row.addView(createYandexIcon(context));

        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView title = CustomDialog.createBoldText(context, "", 14);
        TextView details = CustomDialog.createSecondaryText(context, "", 12);
        texts.addView(title);
        texts.addView(details);
        row.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        Button retry = CustomDialog.createButton(context, str("morphe_export_transcript_retry"), YandexVoiceOver::retry);
        row.addView(retry, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        Button download = CustomDialog.createButton(context, str("morphe_download"), YandexVoiceOver::download);
        row.addView(download, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        Runnable update = new Runnable() {
            @Override
            public void run() {
                title.setText(YandexVoiceOver.getTitle());
                String text = YandexVoiceOver.getDetails();
                details.setText(text);
                details.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
                retry.setVisibility(YandexVoiceOver.getPhase() == YandexVoiceOver.Phase.FAILED
                        ? View.VISIBLE : View.GONE);
                download.setVisibility(YandexVoiceOver.canDownload() ? View.VISIBLE : View.GONE);
                row.removeCallbacks(this);
                row.postDelayed(this, YANDEX_STATUS_UPDATE_MILLISECONDS);
            }
        };
        update.run();
        row.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(@NonNull View view) {
                update.run();
            }

            @Override
            public void onViewDetachedFromWindow(@NonNull View view) {
                view.removeCallbacks(update);
            }
        });
        return row;
    }

    private static View createYandexIcon(Context context) {
        View icon = new View(context) {
            @Override
            protected void onDraw(@NonNull Canvas canvas) {
                YandexStatusDrawable.drawBadge(canvas, getWidth() / 2f, getHeight() / 2f, getWidth() / 2f);
            }
        };
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(Dim.dp24, Dim.dp24);
        params.setMarginEnd(Dim.dp12);
        icon.setLayoutParams(params);
        return icon;
    }

    // Value TextView is stored in the row tag so callers can refresh it without rebuilding the row.
    private static LinearLayout makeValueRow(Context context, String label) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(Dim.dp48);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView labelView = CustomDialog.createBoldText(context, label, 16);
        labelView.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        row.addView(labelView);

        // A long value wraps, and does not squeeze the label.
        TextView valueView = CustomDialog.createText(context, "", 14);
        valueView.setGravity(Gravity.END);
        LinearLayout.LayoutParams valueParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        valueParams.setMarginStart(Dim.dp12);
        valueView.setLayoutParams(valueParams);
        row.addView(valueView);

        ImageView chevron = new ImageView(context);
        chevron.setImageResource(Utils.appIsUsingBoldIcons() ? DRAWABLE_CHEVRON_RIGHT_BOLD : DRAWABLE_CHEVRON_RIGHT);
        chevron.setColorFilter(ThemeUtils.getDialogSecondaryTextColor());
        chevron.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        row.addView(chevron);

        row.setTag(valueView);
        return row;
    }

    private static void refreshEngineRow(LinearLayout row) {
        ((TextView) row.getTag()).setText(getSelectedVoiceName());
    }

    /**
     * @return The name of the voice that speaks the selected language.
     */
    public static String getSelectedVoiceName() {
        String lang = VoiceOverTranslationPatch.resolveTargetLang();

        String voiceId = Settings.VOT_TTS_VOICE_TYPE.get();
        VoiceCatalog.Voice voice = VoiceCatalog.getVoice(voiceId);

        YandexVoice yandexVoice = YandexVoiceOver.resolveVoice();
        if (yandexVoice != YandexVoice.OFF) {
            return getYandexVoiceName(yandexVoice);
        }
        if (Settings.VOT_USE_NATIVE_TTS.get()) {
            return str("morphe_vot_tts_system");
        }
        if (voice != null && (voice.languageTag.equalsIgnoreCase(VoiceCatalog.getIso639(lang)) || voice.isMultilingual)) {
            return voice.dialogDisplayName;
        }
        return VoiceCatalog.getDisplayName(VoiceCatalog.resolve(lang, null));
    }

    private static String getYandexVoiceName(YandexVoice voice) {
        return str(voice == YandexVoice.LIVE ? "morphe_vot_yandex_voice_live" : "morphe_vot_yandex_voice_regular");
    }

    /**
     * Shows a picker in place of the main sheet, which is shown again when the picker is canceled.
     * The picker also cancels itself after a pick.
     *
     * @param mainDialog The main sheet, or null if the picker is not opened from it.
     */
    private static void showPicker(Context context, @Nullable SheetBottomDialog.SlideDialog mainDialog,
                                   SheetBottomDialog.SlideDialog pickerDialog) {
        if (mainDialog != null) {
            mainDialog.dismiss();
            pickerDialog.setOnCancelListener(d -> VOTBottomSheet.show(context));
        }
        PipDismissHelper.dismissOnPip(pickerDialog);
        pickerDialog.show();
    }

    private static void showTranslationServicePicker(Context context, SheetBottomDialog.SlideDialog mainDialog) {
        String[] entries = {
                str("morphe_vot_service_google"),
                str("morphe_vot_service_mymemory"),
                str("morphe_vot_service_openrouter")
        };
        String[] values = { TRANSLATION_SERVICE_GOOGLE, TRANSLATION_SERVICE_MY_MEMORY, TRANSLATION_SERVICE_OPENROUTER };

        LinearLayout pickerRoot = SheetBottomDialog.createMainLayout(
                context, str("morphe_vot_translation_service_title"));

        String selectedService = Settings.VOT_TRANSLATION_SERVICE.get();

        SheetBottomDialog.SlideDialog pickerDialog =
                SheetBottomDialog.createSlideDialog(context, pickerRoot);

        for (int i = 0; i < entries.length; i++) {
            String value = values[i];
            final boolean isOpenRouter = TRANSLATION_SERVICE_OPENROUTER.equals(value);

            LinearLayout row = createCheckedListItem(context, ThemeUtils.getDialogTextColor());
            setItemChecked(row, value.equals(selectedService));
            TextView itemText = row.findViewById(ID_MORPHE_ITEM_TEXT);
            itemText.setText(entries[i]);

            if (isOpenRouter) {
                TextView costView = addItemSummary(row);
                VoiceOverTranslationPatch.fetchOpenRouterModelCost(Settings.VOT_OPENROUTER_MODEL.get(),
                        cost -> costView.setText(cost != null
                                ? VoiceOverTranslationPatch.formatOpenRouterCostPerHundredHours(cost)
                                : ""));
            }

            row.setOnClickListener(v -> {
                if (isOpenRouter && Settings.VOT_OPENROUTER_API_KEY.get().trim().isEmpty()) {
                    new CustomDialog.Builder(context)
                            .setTitle(str("morphe_vot_openrouter_not_configured_title"))
                            .setMessage(str("morphe_vot_openrouter_not_configured_message"))
                            .setOkButton()
                            .show();
                    return;
                }
                Settings.VOT_TRANSLATION_SERVICE.save(value);
                VoiceOverTranslationPatch.reloadTranscript();
                pickerDialog.cancel();
            });

            pickerRoot.addView(row);
        }

        showPicker(context, mainDialog, pickerDialog);
    }

    /**
     * Shows only the voices, for the settings screen.
     */
    public static void showVoicePicker(Context context) {
        VoiceOverTranslationPatch.ensureTts();
        showEnginePicker(context, null);
    }

    private static void showEnginePicker(Context context, @Nullable SheetBottomDialog.SlideDialog mainDialog) {
        String lang = VoiceCatalog.getIso639(VoiceOverTranslationPatch.resolveTargetLang());
        LinearLayout pickerRoot = SheetBottomDialog.createMainLayout(context, str("morphe_vot_tts_voice_type"));
        SheetBottomDialog.SlideDialog pickerDialog =
                SheetBottomDialog.createSlideDialog(context, pickerRoot);
        LinearLayout listLayout = new LinearLayout(context);
        listLayout.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = SheetBottomDialog.addScrollableContent(pickerRoot, listLayout);

        populateVoiceRows(context, listLayout, pickerDialog, lang);
        showPicker(context, mainDialog, pickerDialog);

        EdgeTtsVoiceRepository.load(context, () -> {
            if (!pickerDialog.isShowing()
                    || !lang.equals(VoiceCatalog.getIso639(VoiceOverTranslationPatch.resolveTargetLang()))) {
                return;
            }
            int scrollY = scroll.getScrollY();
            populateVoiceRows(context, listLayout, pickerDialog, lang);
            scroll.post(() -> scroll.scrollTo(0, scrollY));
        });
    }

    private static void populateVoiceRows(Context context, LinearLayout listLayout,
                                          SheetBottomDialog.SlideDialog pickerDialog,
                                          String lang) {
        listLayout.removeAllViews();
        List<VoiceCatalog.Voice> allVoices = VoiceCatalog.getVoicesForLang(lang);
        List<VoiceCatalog.Voice> nativeVoices = new ArrayList<>();
        List<VoiceCatalog.Voice> multilingualVoices = new ArrayList<>();

        if (allVoices != null) {
            for (VoiceCatalog.Voice v : allVoices) {
                if (v.isMultilingual && !v.languageTag.equals(lang)) {
                    multilingualVoices.add(v);
                } else {
                    nativeVoices.add(v);
                }
            }
        }

        Collections.sort(nativeVoices);
        Collections.sort(multilingualVoices);

        String voiceId = Settings.VOT_TTS_VOICE_TYPE.get();
        String selectedValue = Settings.VOT_USE_NATIVE_TTS.get()
                ? TTS_ENGINE_SYSTEM
                : VoiceCatalog.resolve(lang, voiceId);
        // With no cached/online voices, System TTS remains a usable option.
        if (selectedValue == null) selectedValue = TTS_ENGINE_SYSTEM;

        for (YandexVoice voice : YandexVoice.values()) {
            if (YandexVoiceOver.isAvailable(voice, lang)) addYandexVoiceRow(context, listLayout, voice, pickerDialog);
        }
        if (YandexVoiceOver.isSelected()) {
            // The text-to-speech voice is only the fallback.
            selectedValue = "";
        }

        addVoiceRow(context, listLayout, TTS_ENGINE_SYSTEM, str("morphe_vot_tts_system"),
                selectedValue, pickerDialog);
        // A single voice of a gender needs no title.
        addVoiceRows(context, listLayout, nativeVoices, 2, "morphe_vot_voice_gender_male",
                "morphe_vot_voice_gender_female", selectedValue, pickerDialog);
        addVoiceRows(context, listLayout, multilingualVoices, 1, "morphe_vot_voice_gender_male_multilingual",
                "morphe_vot_voice_gender_female_multilingual", selectedValue, pickerDialog);
    }

    /**
     * @param voices         Sorted voices, with a title above the first one of each gender.
     * @param minTitleVoices How many voices of a gender there must be to show its title.
     */
    private static void addVoiceRows(Context context, LinearLayout listLayout, List<VoiceCatalog.Voice> voices,
                                     int minTitleVoices, String maleTitleKey, String femaleTitleKey,
                                     String selectedValue, SheetBottomDialog.SlideDialog pickerDialog) {
        Set<Boolean> titledGenders = new HashSet<>();
        for (VoiceCatalog.Voice voice : voices) {
            if (titledGenders.add(voice.isMale)
                    && voices.stream().filter(v -> v.isMale == voice.isMale).count() >= minTitleVoices) {
                TextView title = CustomDialog.createSectionTitle(context,
                        str(voice.isMale ? maleTitleKey : femaleTitleKey));
                title.setPadding(Dim.dp16, Dim.dp12, Dim.dp16, Dim.dp4);
                listLayout.addView(title);
            }
            addVoiceRow(context, listLayout, voice.id, voice.dialogDisplayName, selectedValue, pickerDialog);
        }
    }

    private static void addYandexVoiceRow(Context context, LinearLayout listLayout, YandexVoice voice,
                                          SheetBottomDialog.SlideDialog pickerDialog) {
        LinearLayout row = createCheckedListItem(context, ThemeUtils.getDialogTextColor());
        setItemChecked(row, YandexVoiceOver.resolveVoice() == voice);
        TextView itemText = row.findViewById(ID_MORPHE_ITEM_TEXT);
        itemText.setText(getYandexVoiceName(voice));
        if (voice == YandexVoice.LIVE) {
            addItemSummary(row).setText(str("morphe_vot_yandex_voice_live_summary"));
        }
        // After the checkmark and its placeholder.
        row.addView(createYandexIcon(context), 2);

        row.setOnClickListener(v -> {
            if (Settings.VOT_YANDEX_VOICE.get() != YandexVoice.OFF) {
                selectYandexVoice(context, voice, pickerDialog);
                return;
            }
            new CustomDialog.Builder(context)
                    .setTitle(str("morphe_vot_yandex_intro_title"))
                    .setMessage(str("morphe_vot_yandex_intro_message"))
                    .setOkButton(() -> selectYandexVoice(context, voice, pickerDialog))
                    .setCancelButton()
                    .show();
        });
        listLayout.addView(row);
    }

    private static void selectYandexVoice(Context context, YandexVoice voice,
                                          SheetBottomDialog.SlideDialog pickerDialog) {
        if (voice == YandexVoice.LIVE && !YandexAccount.isSignedIn()) {
            YandexSignIn.show(context, signedIn -> {
                if (signedIn) selectYandexVoice(context, voice, pickerDialog);
            });
            return;
        }
        Settings.VOT_YANDEX_VOICE.save(voice);
        VoiceOverTranslationPatch.reloadTranscript();
        pickerDialog.cancel();
    }

    private static void addVoiceRow(Context context, LinearLayout listLayout, String value, String label,
                                    String selectedValue, SheetBottomDialog.SlideDialog pickerDialog) {
        final int textColor = ThemeUtils.getDialogTextColor();
        LinearLayout row = createCheckedListItem(context, textColor);
        setItemChecked(row, value.equals(selectedValue));
        TextView itemText = row.findViewById(ID_MORPHE_ITEM_TEXT);
        itemText.setText(label);

        FrameLayout speakerButton = new FrameLayout(context);
        LinearLayout.LayoutParams buttonLp = new LinearLayout.LayoutParams(Dim.dp40, Dim.dp40);
        buttonLp.setMarginStart(Dim.dp8);
        speakerButton.setLayoutParams(buttonLp);

        speakerButton.setBackground(new RippleDrawable(
                ColorStateList.valueOf(Utils.withAlpha(textColor, 60)),
                CustomDialog.createCircleBackground(ThemeUtils.getDialogFaintColor()), null));

        ImageView speaker = new ImageView(context);
        speaker.setImageResource(Utils.appIsUsingBoldIcons() ? DRAWABLE_SPEAKER_BOLD : DRAWABLE_SPEAKER);
        speaker.setColorFilter(ThemeUtils.getDialogSecondaryTextColor());
        speaker.setLayoutParams(new FrameLayout.LayoutParams(Dim.dp24, Dim.dp24, Gravity.CENTER));
        speakerButton.addView(speaker);
        speakerButton.setOnClickListener(v -> VoiceOverTranslationPatch.testSpeak(value));
        row.addView(speakerButton);

        row.setOnClickListener(v -> {
            if (value.equals(TTS_ENGINE_SYSTEM)) {
                Settings.VOT_USE_NATIVE_TTS.save(true);
            } else {
                Settings.VOT_USE_NATIVE_TTS.save(false);
                Settings.VOT_TTS_VOICE_TYPE.save(value);
            }
            if (Settings.VOT_YANDEX_VOICE.get() != YandexVoice.OFF) {
                Settings.VOT_YANDEX_VOICE.save(YandexVoice.OFF);
                VoiceOverTranslationPatch.reloadTranscript();
            }
            VoiceOverTranslationPatch.resetPlaybackState();
            VoiceOverTranslationPatch.interruptSpeech();
            pickerDialog.cancel();
        });

        listLayout.addView(row);
    }

    private static void showLanguagePicker(Context context, String titleKey, StringSetting setting,
                                           String[] langEntries, String[] langValues,
                                           SheetBottomDialog.SlideDialog mainDialog) {
        LinearLayout pickerRoot = SheetBottomDialog.createMainLayout(context, str(titleKey));

        ListView listView = new ListView(context);
        listView.setDivider(null);

        CustomDialogListPreference.ListPreferenceArrayAdapter adapter =
                new CustomDialogListPreference.ListPreferenceArrayAdapter(
                        context,
                        langEntries, langValues, setting.get());
        listView.setAdapter(adapter);

        SheetBottomDialog.SlideDialog pickerDialog =
                SheetBottomDialog.createSlideDialog(context, pickerRoot);

        listView.setOnItemClickListener((parent, view, position, id) -> {
            setting.save(langValues[position]);
            VoiceOverTranslationPatch.reloadTranscript();
            pickerDialog.cancel();
        });

        pickerRoot.addView(listView);
        showPicker(context, mainDialog, pickerDialog);
    }

    private static String getLangDisplayName(String code, String[] langEntries, String[] langValues) {
        for (int i = 0, length = langValues.length; i < length; i++) {
            if (langValues[i].equals(code)) return langEntries[i];
        }
        return langEntries[0];
    }
}
