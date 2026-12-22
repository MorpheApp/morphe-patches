/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference.captions;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;
import android.widget.Switch;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.youtube.patches.captions.CaptionDialogs;
import app.morphe.extension.youtube.patches.captions.CaptionLanguage;
import app.morphe.extension.youtube.patches.captions.CaptionLanguageChoices;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.settings.preference.SummaryLabels;

/** A single editor for automatic language priority or shortcuts in Auto-translate. */
@SuppressWarnings({"unused", "deprecation"})
public final class CaptionLanguageOrderPreference extends Preference {
    public CaptionLanguageOrderPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    private boolean isAutoTranslateMenu() {
        return "morphe_caption_translation_menu".equals(getKey());
    }

    private List<String> readOrder() {
        return isAutoTranslateMenu() ? CaptionLanguageChoices.favorites() : CaptionLanguageChoices.preferredOrder();
    }

    @Override
    public CharSequence getSummary() {
        List<String> order = readOrder();
        List<String> labels = new ArrayList<>(order.size());
        for (String code : order) labels.add(CaptionLanguagePreference.label(getContext(), code));
        String languages = SummaryLabels.join(labels);
        if (!isAutoTranslateMenu()) {
            return order.isEmpty() ? str("morphe_caption_language_order_empty") : languages;
        }

        List<String> details = new ArrayList<>(3);
        if (!order.isEmpty()) details.add(str("morphe_caption_menu_favorites_summary", languages));
        if (Settings.CAPTION_SHOW_RECENT_LANGUAGES.get()) {
            details.add(str("morphe_caption_menu_recent_enabled"));
        }
        if (Settings.AUTO_TRANSLATE_ADDITIONAL_LANGUAGES.get()) {
            details.add(str("morphe_caption_menu_additional_enabled"));
        }
        return details.isEmpty() ? str("morphe_caption_translation_menu_summary") : String.join("\n", details);
    }

    @Override
    protected void onClick() {
        List<String> saved = readOrder();
        final boolean menu = isAutoTranslateMenu();
        var dialog = CaptionLanguagePreference.languagesDialog(getContext(), getTitle(), saved, menu);
        String limit = str("morphe_caption_language_limit", CaptionLanguage.ORDER_LIMIT);
        String available = str("morphe_caption_language_available");
        if (!menu) {
            CaptionDialogs.show(dialog.setMessage(str("morphe_caption_language_priority_hint"))
                    .setOrdered(CaptionLanguage.ORDER_LIMIT, limit, str("morphe_caption_language_selected"),
                            available, str("morphe_caption_language_order_empty"))
                    .setOnSave(pending -> {
                        if (pending.equals(saved)) return;
                        Settings.CAPTION_LANGUAGE_ORDER.save(String.join(",", pending));
                        AbstractPreferenceFragment.setRestartNeeded();
                        notifyChanged();
                    }));
            return;
        }

        Switch recent = menuSwitch("morphe_caption_translation_menu_recent", Settings.CAPTION_SHOW_RECENT_LANGUAGES);
        Switch additional = menuSwitch("morphe_caption_translation_menu_additional",
                Settings.AUTO_TRANSLATE_ADDITIONAL_LANGUAGES);
        if (recent.isChecked() && !Settings.CAPTION_RECENT_LANGUAGES.get().isEmpty()) {
            dialog.setMessage(str("morphe_caption_recent_history_hint"));
        }
        CaptionDialogs.show(dialog.setOrdered(CaptionLanguage.ORDER_LIMIT, limit, str("morphe_caption_favorites_title"),
                        available, str("morphe_caption_favorites_empty"))
                .addContent(recent)
                .addContent(additional)
                .setOnSave(pending -> {
                    Settings.CAPTION_FAVORITES.save(String.join(",", pending));
                    Settings.CAPTION_SHOW_RECENT_LANGUAGES.save(recent.isChecked());
                    CaptionLanguageChoices.clearDisabledHistory();
                    Settings.AUTO_TRANSLATE_ADDITIONAL_LANGUAGES.save(additional.isChecked());
                    notifyChanged();
                }));
    }

    private Switch menuSwitch(String key, BooleanSetting setting) {
        return CustomDialog.createSwitch(getContext(), str(key), setting.get());
    }
}
