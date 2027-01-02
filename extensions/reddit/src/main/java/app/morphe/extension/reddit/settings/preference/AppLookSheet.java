/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7456
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import app.morphe.extension.reddit.patches.AppLook;
import app.morphe.extension.reddit.patches.AppLook.Id;
import app.morphe.extension.reddit.patches.AppLook.Part;
import app.morphe.extension.reddit.patches.AppLooks;
import app.morphe.extension.reddit.patches.GlassNavigationBarPatch;
import app.morphe.extension.reddit.patches.GlassNavigationBarPreset;
import app.morphe.extension.reddit.patches.ThemeColorPreset;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;
import app.morphe.extension.shared.ui.SheetBottomDialog.SlideDialog;

/**
 * Confirmation sheet that lists which parts change before applying an {@link AppLook}.
 */
final class AppLookSheet {

    private static final String ARROW = " → ";
    private static final String PRESET_KEY = "morphe_glass_navigation_bar_preset";

    private static final Set<Setting<?>> BAR_BUTTON_SETTINGS = Set.of(
            Settings.NAVIGATION_BAR_TABS,
            Settings.NAVIGATION_BAR_FAVORITE_SUBREDDIT,
            Settings.NAVIGATION_BAR_CUSTOM_FEED,
            Settings.NAVIGATION_BAR_CUSTOM_FEED_NAME
    );

    /**
     * @param oldValue Null if the values are not shown.
     */
    private record ChangeRow(String title, @Nullable String oldValue, String newValue) {
    }

    private AppLookSheet() {
    }

    /**
     * @param onChanged Called after the look is applied or selected.
     */
    static void show(Context context, AppLook look, Runnable onChanged) {
        try {
            AppLooks looks = AppLooks.get();
            List<ChangeRow> changes = getChangeRows(looks, look);
            LinearLayout mainLayout = SheetBottomDialog.createMainLayout(context, look.getName());
            LinearLayout body = new LinearLayout(context);
            body.setOrientation(LinearLayout.VERTICAL);
            SheetBottomDialog.addScrollableContent(mainLayout, body);
            SlideDialog dialog = SheetBottomDialog.createSlideDialog(context, mainLayout);

            if (changes.isEmpty()) {
                // Another look with the same values can be the selected one.
                looks.select(look);
                onChanged.run();
                addNote(body, str("morphe_app_look_in_use"), 15);
                mainLayout.addView(CustomDialog.createButtonRow(context,
                        CustomDialog.createButton(context, str("morphe_settings_close"), dialog::dismiss)));
            } else {
                TextView count = addNote(body, changes.size() == 1
                        ? str("morphe_app_look_change_one")
                        : str("morphe_app_look_change_many", changes.size()), 14);
                count.setPadding(0, 0, 0, Dim.dp12);

                for (ChangeRow change : changes) {
                    if (change != changes.get(0)) {
                        body.addView(SheetBottomDialog.createDivider(context));
                    }
                    body.addView(createChangeView(context, change));
                }

                if (looks.needsRestart(look)) {
                    TextView restartNote = addNote(body, str("morphe_app_look_restart_note"), 13);
                    restartNote.setPadding(0, Dim.dp12, 0, 0);
                }

                mainLayout.addView(CustomDialog.createButtonRow(context,
                        CustomDialog.createButton(context,
                                ResourceUtils.getSystemStringByLocale("cancel",
                                        BaseSettings.MORPHE_LANGUAGE.get().getLocale()),
                                dialog::dismiss),
                        CustomDialog.createAccentButton(context, str("morphe_theme_apply"), () -> {
                            try {
                                looks.apply(look);
                                dialog.dismiss();
                                onChanged.run();
                            } catch (Exception ex) {
                                Logger.printException(() -> "apply look failure", ex);
                            }
                        })));
            }

            dialog.show();
        } catch (Exception ex) {
            Logger.printException(() -> "show failure", ex);
        }
    }

    private static TextView addNote(LinearLayout body, String text, float sizeSp) {
        TextView note = CustomDialog.createSecondaryText(body.getContext(), text, sizeSp);
        body.addView(note, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return note;
    }

    private static List<ChangeRow> getChangeRows(AppLooks looks, AppLook look) {
        List<ChangeRow> rows = new ArrayList<>();
        for (Part part : looks.getChangedParts(look)) {
            rows.add(new ChangeRow(getPartTitle(part),
                    getPartValue(part, Setting::get, null), getPartValue(part, look::valueOf, look)));
        }
        boolean barButtonsAdded = false;
        for (Setting<?> setting : looks.getChangedExtras(look)) {
            if (BAR_BUTTON_SETTINGS.contains(setting)) {
                // One preference saves all of them.
                if (!barButtonsAdded) {
                    rows.add(new ChangeRow(str("morphe_app_look_bar_buttons"),
                            null, str("morphe_app_look_as_saved")));
                    barButtonsAdded = true;
                }
            } else if (setting instanceof StringSetting) {
                rows.add(new ChangeRow(str(setting.key + "_title"), null,
                        look.id == Id.REDDIT ? look.getName() : str("morphe_app_look_as_saved")));
            } else {
                rows.add(new ChangeRow(str(setting.key + "_title"),
                        getValue(setting, setting.get()), getValue(setting, look.valueOf(setting))));
            }
        }
        return rows;
    }

    private static View createChangeView(Context context, ChangeRow change) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, Dim.dp8, 0, Dim.dp8);

        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.42f);
        titleParams.setMarginEnd(Dim.dp12);
        row.addView(CustomDialog.createText(context, change.title, 14), titleParams);

        SpannableStringBuilder values = new SpannableStringBuilder();
        if (change.oldValue != null) {
            values.append(change.oldValue, new ForegroundColorSpan(ThemeUtils.getDialogSecondaryTextColor()),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE).append(ARROW);
        }
        values.append(change.newValue);
        TextView valuesView = CustomDialog.createText(context, values, 14);
        valuesView.setGravity(Gravity.END);
        row.addView(valuesView, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.58f));

        return row;
    }

    private static String getPartTitle(Part part) {
        return switch (part) {
            case BAR -> str(GlassNavigationBarPatch.isPatchIncluded()
                    ? "morphe_navigation_bar_screen_title"
                    : Settings.HIGH_CONTRAST_NAVIGATION_BUTTONS.key + "_title");
            case COLORS -> str("morphe_theme_picker_colors");
            default -> str(part.setting.key + "_title");
        };
    }

    /**
     * @param values Value of each setting, either of the current settings or of the look.
     * @param look   The look those values belong to, or null for the current settings.
     */
    private static String getPartValue(Part part, Function<Setting<?>, Object> values,
                                       @Nullable AppLook look) {
        return switch (part) {
            case BAR -> getBarValue(values);
            case SEARCH -> getSwitchValue((boolean) values.apply(Settings.GLASS_NAVIGATION_BAR)
                    && (boolean) values.apply(part.setting));
            case COLORS -> {
                ThemeColorPreset preset = ThemeColorPreset.find(values);
                if (preset != null) {
                    yield preset.getName();
                }
                yield look != null && look.id != Id.MINE ? look.getName() : str("morphe_app_look_custom");
            }
            default -> getValue(part.setting, values.apply(part.setting));
        };
    }

    private static String getBarValue(Function<Setting<?>, Object> values) {
        final boolean highContrast = (boolean) values.apply(Settings.HIGH_CONTRAST_NAVIGATION_BUTTONS);
        if (!GlassNavigationBarPatch.isPatchIncluded()) {
            return getSwitchValue(highContrast);
        }
        // The settings of the glass bar do nothing while it is off.
        final boolean redditBar = !highContrast && !(boolean) values.apply(Settings.GLASS_NAVIGATION_BAR);
        return getEntry(PRESET_KEY, (redditBar
                ? GlassNavigationBarPreset.REDDIT
                : GlassNavigationBarPreset.find(values, false)).name());
    }

    private static String getValue(Setting<?> setting, Object value) {
        if (value instanceof Boolean enabled) {
            return getSwitchValue(enabled);
        }
        return value instanceof Enum<?> ? getEntry(setting.key, value.toString()) : value.toString();
    }

    private static String getSwitchValue(boolean enabled) {
        return str(enabled ? "morphe_app_look_on" : "morphe_app_look_off");
    }

    private static String getEntry(String key, String value) {
        final int index = Arrays.asList(ResourceUtils.getStringArray(key + "_entry_values")).indexOf(value);
        return index < 0 ? value : ResourceUtils.getStringArray(key + "_entries")[index];
    }
}
