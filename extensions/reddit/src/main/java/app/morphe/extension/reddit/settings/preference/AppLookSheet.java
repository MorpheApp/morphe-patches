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
import java.util.List;
import java.util.function.Function;

import app.morphe.extension.reddit.patches.AppLook;
import app.morphe.extension.reddit.patches.AppLook.Part;
import app.morphe.extension.reddit.patches.AppLooks;
import app.morphe.extension.reddit.patches.GlassNavigationBarPatch;
import app.morphe.extension.reddit.patches.GlassNavigationBarPreset;
import app.morphe.extension.reddit.patches.ThemeColorPreset;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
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

    private static final String ARROW = " \u2192 ";
    private static final String PRESET_KEY = "morphe_glass_navigation_bar_preset";

    private record ChangeRow(String label, @Nullable String oldValue, String newValue) {
    }

    private AppLookSheet() {
    }

    static void show(Context context, AppLook look, Runnable onChanged) {
        try {
            AppLooks looks = AppLooks.get();
            List<ChangeRow> rows = collectRows(looks, look);
            LinearLayout mainLayout = SheetBottomDialog.createMainLayout(context, look.getName());
            SlideDialog[] dialogRef = new SlideDialog[1];

            LinearLayout body = new LinearLayout(context);
            body.setOrientation(LinearLayout.VERTICAL);

            if (rows.isEmpty()) {
                AppLook current = looks.getCurrent();
                if (current == null || current.id != look.id) {
                    looks.select(look);
                    onChanged.run();
                }
                body.addView(CustomDialog.createSecondaryText(context, str("morphe_app_look_in_use"), 15),
                        new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                SheetBottomDialog.addScrollableContent(mainLayout, body);
                mainLayout.addView(CustomDialog.createButtonRow(context,
                        CustomDialog.createButton(context, str("morphe_settings_close"),
                                () -> dismiss(dialogRef[0]))));
            } else {
                String countText = rows.size() == 1
                        ? str("morphe_app_look_change_one")
                        : str("morphe_app_look_change_many", rows.size());
                TextView subtitle = CustomDialog.createSecondaryText(context, countText, 14);
                LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                subParams.bottomMargin = Dim.dp12;
                body.addView(subtitle, subParams);

                final int textColor = ThemeUtils.getDialogTextColor();
                final int secondaryColor = ThemeUtils.getDialogSecondaryTextColor();
                for (int i = 0; i < rows.size(); i++) {
                    if (i > 0) {
                        body.addView(SheetBottomDialog.createDivider(context));
                    }
                    ChangeRow row = rows.get(i);
                    body.addView(createChangeRow(
                            context,
                            row.label,
                            row.oldValue,
                            row.newValue,
                            textColor,
                            secondaryColor));
                }

                if (looks.needsRestart(look)) {
                    TextView restartNote = CustomDialog.createSecondaryText(
                            context, str("morphe_app_look_restart_note"), 13);
                    LinearLayout.LayoutParams noteParams = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    noteParams.topMargin = Dim.dp12;
                    body.addView(restartNote, noteParams);
                }

                SheetBottomDialog.addScrollableContent(mainLayout, body);
                mainLayout.addView(CustomDialog.createButtonRow(context,
                        CustomDialog.createButton(context, str("morphe_app_look_cancel"),
                                () -> dismiss(dialogRef[0])),
                        CustomDialog.createAccentButton(context, str("morphe_theme_apply"), () -> {
                            try {
                                looks.apply(look);
                                dismiss(dialogRef[0]);
                                onChanged.run();
                            } catch (Exception ex) {
                                Logger.printException(() -> "apply look failure", ex);
                            }
                        })));
            }

            dialogRef[0] = SheetBottomDialog.createSlideDialog(context, mainLayout);
            dialogRef[0].show();
        } catch (Exception ex) {
            Logger.printException(() -> "show failure", ex);
        }
    }

    private static void dismiss(SlideDialog dialog) {
        if (dialog != null) {
            dialog.dismiss();
        }
    }

    private static List<ChangeRow> collectRows(AppLooks looks, AppLook look) {
        List<ChangeRow> rows = new ArrayList<>();
        for (Part part : looks.getChangedParts(look)) {
            rows.add(new ChangeRow(
                    partLabel(part),
                    partValue(part, look, false),
                    partValue(part, look, true)));
        }
        boolean barButtonsAdded = false;
        for (Setting<?> setting : looks.getChangedExtras(look)) {
            if (isBarButtonSetting(setting)) {
                if (!barButtonsAdded) {
                    rows.add(new ChangeRow(
                            str("morphe_app_look_bar_buttons"),
                            null,
                            str("morphe_app_look_as_saved")));
                    barButtonsAdded = true;
                }
            } else if (setting instanceof StringSetting) {
                rows.add(new ChangeRow(
                        str(setting.key + "_title"),
                        null,
                        str("morphe_app_look_as_saved")));
            } else {
                rows.add(new ChangeRow(
                        str(setting.key + "_title"),
                        extraValue(setting, setting.get()),
                        extraValue(setting, look.valueOf(setting))));
            }
        }
        return rows;
    }

    private static boolean isBarButtonSetting(Setting<?> setting) {
        return setting == Settings.NAVIGATION_BAR_TABS
                || setting == Settings.NAVIGATION_BAR_FAVORITE_SUBREDDIT
                || setting == Settings.NAVIGATION_BAR_CUSTOM_FEED
                || setting == Settings.NAVIGATION_BAR_CUSTOM_FEED_NAME;
    }

    private static String extraValue(Setting<?> setting, Object value) {
        if (value instanceof Boolean enabled) {
            return boolLabel(enabled);
        }
        if (value instanceof Enum<?>) {
            return arrayLabel(setting.key, String.valueOf(value));
        }
        return String.valueOf(value);
    }

    private static View createChangeRow(Context context,
                                        String label,
                                        @Nullable String oldValue,
                                        String newValue,
                                        int textColor,
                                        int secondaryColor) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP);
        row.setPadding(0, Dim.dp8, 0, Dim.dp8);

        TextView labelView = CustomDialog.createText(context, label, 14);
        labelView.setTextColor(textColor);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.42f);
        labelParams.setMarginEnd(Dim.dp12);
        row.addView(labelView, labelParams);

        final CharSequence valuesText;
        if (oldValue == null) {
            valuesText = newValue;
        } else {
            SpannableStringBuilder diff = new SpannableStringBuilder();
            diff.append(oldValue);
            diff.setSpan(new ForegroundColorSpan(secondaryColor), 0, oldValue.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            diff.append(ARROW);
            diff.append(newValue);
            valuesText = diff;
        }

        TextView valuesView = CustomDialog.createText(context, valuesText, 14);
        valuesView.setTextColor(textColor);
        valuesView.setGravity(Gravity.END);
        LinearLayout.LayoutParams valuesParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.58f);
        row.addView(valuesView, valuesParams);

        return row;
    }

    private static String partLabel(Part part) {
        return switch (part) {
            case BAR -> GlassNavigationBarPatch.isPatchIncluded()
                    ? str("morphe_navigation_bar_screen_title")
                    : str(Settings.HIGH_CONTRAST_NAVIGATION_BUTTONS.key + "_title");
            case SEARCH -> str(Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON.key + "_title");
            case HOME_TABS -> str(Settings.GLASS_NAVIGATION_BAR_TOP_TABS.key + "_title");
            case TABS -> str(Settings.TAB_STYLE.key + "_title");
            case CORNERS -> str(Settings.CORNER_STYLE.key + "_title");
            case TITLES -> str(Settings.TITLE_STYLE.key + "_title");
            case LOADING -> str(Settings.LOADING_STYLE.key + "_title");
            case BUTTONS -> str(Settings.POST_BUTTON_STYLE.key + "_title");
            case CARDS -> str(Settings.POST_CARD_STYLE.key + "_title");
            case AVATARS -> str(Settings.AVATAR_SHAPE.key + "_title");
            case COLORS -> str("morphe_theme_picker_colors");
        };
    }

    private static String partValue(Part part, AppLook look, boolean isNew) {
        Function<Setting<?>, Object> values = isNew ? look::valueOf : Setting::get;
        return switch (part) {
            case BAR -> GlassNavigationBarPatch.isPatchIncluded()
                    ? barLabel(values)
                    : boolLabel(Boolean.TRUE.equals(values.apply(Settings.HIGH_CONTRAST_NAVIGATION_BUTTONS)));
            case SEARCH -> boolLabel(Boolean.TRUE.equals(values.apply(Settings.GLASS_NAVIGATION_BAR))
                    && Boolean.TRUE.equals(values.apply(Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON)));
            case HOME_TABS -> boolLabel(Boolean.TRUE.equals(values.apply(Settings.GLASS_NAVIGATION_BAR_TOP_TABS)));
            case TABS -> arrayLabel(Settings.TAB_STYLE, values);
            case CORNERS -> arrayLabel(Settings.CORNER_STYLE, values);
            case TITLES -> arrayLabel(Settings.TITLE_STYLE, values);
            case LOADING -> arrayLabel(Settings.LOADING_STYLE, values);
            case BUTTONS -> arrayLabel(Settings.POST_BUTTON_STYLE, values);
            case CARDS -> arrayLabel(Settings.POST_CARD_STYLE, values);
            case AVATARS -> arrayLabel(Settings.AVATAR_SHAPE, values);
            case COLORS -> themeLabel(values);
        };
    }

    private static String barLabel(Function<Setting<?>, Object> values) {
        final GlassNavigationBarPreset preset;
        if (Boolean.FALSE.equals(values.apply(Settings.GLASS_NAVIGATION_BAR))
                && Boolean.FALSE.equals(values.apply(Settings.HIGH_CONTRAST_NAVIGATION_BUTTONS))) {
            preset = GlassNavigationBarPreset.REDDIT;
        } else {
            preset = GlassNavigationBarPreset.find(values, false);
        }
        return arrayLabel(PRESET_KEY, preset.name());
    }

    private static String themeLabel(Function<Setting<?>, Object> values) {
        ThemeColorPreset preset = ThemeColorPreset.find(values);
        return preset != null ? preset.getName() : str("morphe_app_look_custom");
    }

    private static String boolLabel(boolean enabled) {
        return str(enabled ? "morphe_app_look_on" : "morphe_app_look_off");
    }

    private static String arrayLabel(Setting<?> setting, Function<Setting<?>, Object> values) {
        return arrayLabel(setting.key, String.valueOf(values.apply(setting)));
    }

    private static String arrayLabel(String key, String value) {
        CharSequence[] entries = ResourceUtils.getStringArray(key + "_entries");
        CharSequence[] entryValues = ResourceUtils.getStringArray(key + "_entry_values");
        for (int i = 0, length = Math.min(entries.length, entryValues.length); i < length; i++) {
            if (value.equals(entryValues[i].toString())) {
                return entries[i].toString();
            }
        }
        return value;
    }
}
