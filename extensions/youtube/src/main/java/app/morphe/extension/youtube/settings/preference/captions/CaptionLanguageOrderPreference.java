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


import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.youtube.patches.captions.CaptionLanguage;
import app.morphe.extension.youtube.settings.Settings;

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
        return isAutoTranslateMenu() ? CaptionLanguage.favorites() : CaptionLanguage.preferredOrder();
    }

    @Override
    public CharSequence getSummary() {
        List<String> order = readOrder();
        List<String> labels = new ArrayList<>(order.size());
        for (String code : order) labels.add(CaptionLanguagePreference.label(getContext(), code));
        String languages = String.join(str("morphe_caption_language_separator"), labels);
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
        return details.isEmpty() ? str("morphe_caption_menu_default") : String.join("\n", details);
    }

    @Override
    protected void onClick() {
        List<String> saved = readOrder();
        boolean menu = isAutoTranslateMenu();
        CaptionLanguagePicker.show(getContext(), getTitle(), menu ? CaptionLanguagePicker.Mode.FAVORITES
                : CaptionLanguagePicker.Mode.ORDER, saved, pending -> {
                    if (pending.equals(saved)) return;
                    String order = String.join(",", pending);
                    if (menu) Settings.CAPTION_FAVORITES.save(order);
                    else {
                        Settings.CAPTION_LANGUAGE_ORDER.save(order);
                        AbstractPreferenceFragment.setRestartNeeded();
                    }
                }, this::notifyChanged);
    }
}
