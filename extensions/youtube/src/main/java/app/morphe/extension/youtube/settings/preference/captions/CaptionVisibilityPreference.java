/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference.captions;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.youtube.settings.preference.captions.CaptionEditorViews.*;

import android.content.Context;
import android.os.Bundle;
import android.util.AttributeSet;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.youtube.patches.captions.CaptionChannelMemory;
import app.morphe.extension.youtube.patches.captions.CaptionChannelMemory.Choice;
import app.morphe.extension.youtube.patches.captions.CaptionDialogs;
import app.morphe.extension.youtube.patches.captions.CaptionVisibility.AutoCaptionsStyle;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings({"unused", "deprecation"})
public final class CaptionVisibilityPreference extends CustomDialogListPreference {
    public CaptionVisibilityPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    public CharSequence getSummary() {
        int shorts = findIndexOfValue(Settings.SHORTS_AUTO_CAPTIONS_STYLE.get().name());
        CharSequence regular = getEntry();
        if (regular == null) regular = str("morphe_auto_captions_style_entry_default");
        CharSequence shortsLabel = shorts < 0
                ? str("morphe_shorts_auto_captions_style_entry_inherit") : getEntries()[shorts];
        return str("morphe_caption_regular_videos") + " · " + regular + "\n"
                + str("morphe_shorts_title") + " · " + shortsLabel;
    }

    @Override
    protected void showDialog(Bundle state) {
        new Editor().show();
    }

    /** Keep both choices local to the dialog until Save, including while the modes are linked. */
    private final class Editor {
        private AutoCaptionsStyle regular = getEntry() == null
                ? AutoCaptionsStyle.DEFAULT : AutoCaptionsStyle.valueOf(getValue());
        private AutoCaptionsStyle shorts = Settings.SHORTS_AUTO_CAPTIONS_STYLE.get();
        private final Switch linked = CustomDialog.createSwitch(getContext(),
                str("morphe_caption_link_shorts"), shorts == AutoCaptionsStyle.INHERIT);
        private final LinearLayout tabs = segments(getContext());
        private final LinearLayout list = column(getContext());
        private boolean editingShorts;

        void show() {
            var content = column(getContext());
            content.addView(linked);
            View rule = divider(content);
            content.addView(tabs);
            segment(tabs, str("morphe_caption_regular_videos"), true, () -> edit(false));
            segment(tabs, str("morphe_shorts_title"), false, () -> edit(true));
            rule.setVisibility(linked.isChecked() ? View.VISIBLE : View.GONE);
            linked.setOnCheckedChangeListener((button, checked) -> {
                rule.setVisibility(checked ? View.VISIBLE : View.GONE);
                edit(!checked);
            });

            content.addView(list);
            CharSequence[] entries = getEntriesForDialog();
            CharSequence[] values = getEntryValues();
            int color = ThemeUtils.getDialogTextColor();
            for (int i = 0; i < entries.length; i++) {
                AutoCaptionsStyle mode = AutoCaptionsStyle.valueOf(values[i].toString());
                var row = createCheckedListItem(getContext(), color);
                TextView label = row.findViewById(ID_MORPHE_ITEM_TEXT);
                label.setText(entries[i]);
                row.setTag(mode);
                row.setFocusable(true);
                row.setOnClickListener(v -> {
                    if (editingShorts) shorts = mode;
                    else regular = mode;
                    updateChecks();
                });
                list.addView(row);
            }
            edit(false);
            var dialog = new CustomDialog.Builder(getContext())
                    .setTitle(getTitle().toString())
                    .addScrollableContent(content)
                    .setOkButton(str("morphe_settings_save"), this::save)
                    .setCancelButton()
                    .build();
            CaptionDialogs.show(dialog.getDialog(), CaptionVisibilityPreference.this::clearHighlightedEntriesForDialog);
        }

        private void edit(boolean showShorts) {
            editingShorts = showShorts;
            if (showShorts && shorts == AutoCaptionsStyle.INHERIT) shorts = regular;
            tabs.setVisibility(linked.isChecked() ? View.GONE : View.VISIBLE);
            tabs.getChildAt(0).setSelected(!showShorts);
            tabs.getChildAt(1).setSelected(showShorts);
            updateChecks();
        }

        private void updateChecks() {
            AutoCaptionsStyle selected = editingShorts ? shorts : regular;
            for (int i = 0; i < list.getChildCount(); i++) {
                View row = list.getChildAt(i);
                boolean checked = row.getTag() == selected;
                setItemChecked(row, checked);
                row.setSelected(checked);
            }
        }

        private void save() {
            String value = regular.name();
            if (!value.equals(getValue())) {
                if (!callChangeListener(value)) return;
                setValue(value);
                // Forget saved channel choices now, so changing the mode back does not restore them.
                CaptionChannelMemory.clear(Choice.VISIBILITY);
                var reset = findPreferenceInHierarchy(Settings.CAPTION_CHANNEL_MEMORY.key + "_reset");
                if (reset instanceof CaptionChannelMemoryResetPreference pref) pref.updateFromSetting();
            }
            Settings.SHORTS_AUTO_CAPTIONS_STYLE.save(linked.isChecked() ? AutoCaptionsStyle.INHERIT : shorts);
            notifyChanged();
        }
    }
}
