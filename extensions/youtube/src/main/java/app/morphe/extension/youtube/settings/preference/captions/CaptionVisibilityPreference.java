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
import android.os.Bundle;
import android.util.AttributeSet;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.patches.captions.AutoCaptionsPatch;
import app.morphe.extension.youtube.patches.captions.CaptionDialogs;
import app.morphe.extension.youtube.patches.captions.CaptionVisibility.AutoCaptionsStyle;
import app.morphe.extension.youtube.patches.captions.CaptionVisibility.ManualVisibility;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings({"unused", "deprecation"})
public final class CaptionVisibilityPreference extends CustomDialogListPreference {
    public CaptionVisibilityPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected boolean callChangeListener(Object newValue) {
        if (java.util.Objects.equals(getValue(), newValue) || !super.callChangeListener(newValue)) return false;
        AutoCaptionsPatch.resetRememberedChoices();
        if (getPreferenceManager().findPreference("morphe_caption_reset_cc")
                instanceof CaptionVisibilityResetPreference reset) reset.refresh();
        return true;
    }

    @Override
    protected void showDialog(Bundle state) {
        CharSequence[] values = getEntryValues();
        var dialog = createListDialog(getContext(), getTitle().toString(), getEntriesForDialog(),
                values, getValue(), index -> {
                    String value = values[index].toString();
                    if (callChangeListener(value)) setValue(value);
                });
        ListView list = dialog.findViewById(android.R.id.list);
        if (list != null && list.getParent() instanceof LinearLayout content) {
            TextView hint = new TextView(getContext());
            hint.setText(str("morphe_caption_visibility_reset_hint"));
            hint.setTextSize(14);
            hint.setTextColor(ThemeUtils.getDialogTextColor());
            hint.setPadding(0, Dim.dp8, 0, Dim.dp8);
            content.addView(hint, content.indexOfChild(list), new LinearLayout.LayoutParams(-1, -2));
        }
        CaptionDialogs.show(dialog, this::clearHighlightedEntriesForDialog);
    }

    @Override
    public CharSequence getSummary() {
        CharSequence entry = getEntry();
        AutoCaptionsStyle previous = Settings.SHORTS_AUTO_CAPTIONS_STYLE.get();
        boolean changedShortsMode = Settings.SHORTS_CAPTION_VISIBILITY.get() == ManualVisibility.LEGACY
                && previous != Settings.AUTO_CAPTIONS_STYLE.get()
                && (previous == AutoCaptionsStyle.WITH_VOLUME_ONLY
                || previous == AutoCaptionsStyle.WITHOUT_VOLUME_ONLY || previous == AutoCaptionsStyle.DEFAULT);
        if (changedShortsMode) {
            String summary = str("morphe_caption_shorts_mode_migrated");
            return entry == null ? summary : entry + "\n" + summary;
        }
        return entry == null ? str("morphe_auto_captions_style_entry_default") : entry;
    }
}
