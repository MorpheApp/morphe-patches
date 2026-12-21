/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6665
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.theme;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.ColorMatrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.preference.Preference;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.settings.preference.ColorPickerPreference;
import app.morphe.extension.shared.settings.preference.ColorPickerView;
import app.morphe.extension.shared.theme.ThemeColorPatch.ThemeColor;
import app.morphe.extension.shared.theme.ThemeColorPatch.ThemeColorDark;
import app.morphe.extension.shared.theme.ThemeColorPatch.ThemeColorLight;
import app.morphe.extension.shared.ui.ColorDot;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * One dialog for the theme: the background, the text and the accent color of the dark and the light theme,
 * and the light theme of an app that has none of its own. The settings screen and the dialog show the picked
 * colors with a filter until the restart, except for the color picker and the color dots, which show the
 * colors themselves.
 */
@SuppressWarnings({"unused", "deprecation"})
public class ThemeColorPreference extends Preference {

    private static final int DARK = 0;
    private static final int LIGHT = 1;

    private static final int BACKGROUND = 0;
    private static final int FOREGROUND = 1;
    private static final int ACCENT = 2;

    private static final String[] ROLE_TITLE_KEYS = {
            "morphe_theme_colors_background",
            "morphe_theme_colors_foreground",
            "morphe_theme_colors_accent"
    };

    private static final StringSetting[] CUSTOM_SETTINGS = {
            SharedYouTubeSettings.THEME_COLOR_DARK_CUSTOM,
            SharedYouTubeSettings.THEME_COLOR_LIGHT_CUSTOM
    };

    private static final StringSetting[] FOREGROUND_SETTINGS = {
            SharedYouTubeSettings.THEME_COLOR_DARK_FOREGROUND,
            SharedYouTubeSettings.THEME_COLOR_LIGHT_FOREGROUND
    };

    private static final StringSetting[] ACCENT_SETTINGS = {
            SharedYouTubeSettings.THEME_COLOR_DARK_ACCENT,
            SharedYouTubeSettings.THEME_COLOR_LIGHT_ACCENT
    };

    /**
     * A preset: a listed background, or a background of its own that needs an overlay of the app,
     * with the text and the accent that go with it. A listed one also carries its color, for the
     * inverted light theme, whose background has no resources. A Material You one follows the system
     * palette with its text and accent too, so they keep matching its background after the wallpaper changes.
     */
    private record Preset(@Nullable ThemeColor listed, @ColorInt int background,
                          @ColorInt int foreground, @ColorInt int accent,
                          @Nullable String systemForeground, @Nullable String systemAccent) {
        Preset(@Nullable ThemeColor listed, @ColorInt int background,
               @ColorInt int foreground, @ColorInt int accent) {
            this(listed, background, foreground, accent, null, null);
        }
    }

    /**
     * The system color of each role and theme that the switch gives it. The background follows the system
     * palette with its listed colors of Material You instead.
     */
    private static final String[][] SYSTEM_COLORS = {
            {null, null},
            {"@android:color/system_neutral1_50", "@android:color/system_neutral1_900"},
            {"@android:color/system_accent1_200", "@android:color/system_accent1_600"}
    };

    private static final int RED = ThemeColorPatch.APP_ACCENT;

    private static final Preset[] DARK_PRESETS = {
            new Preset(ThemeColorDark.PURE_BLACK, Color.BLACK, Color.WHITE, RED),
            new Preset(ThemeColorDark.APP_DEFAULT, 0xFF0F0F0F, Color.WHITE, RED),
            new Preset(ThemeColorDark.CLASSIC_YOUTUBE, 0xFF212121, Color.WHITE, RED),
            new Preset(ThemeColorDark.CATPPUCCIN_MOCHA, 0xFF181825, 0xFFCDD6F4, 0xFFF38BA8),
            new Preset(ThemeColorDark.DARK_BLUE, 0xFF001029, 0xFFE0E8FF, 0xFF7AA2F7),
            new Preset(ThemeColorDark.DARK_PINK, 0xFF290025, 0xFFFFE0F7, 0xFFFF6EC7),
            new Preset(ThemeColorDark.DARK_GREEN, 0xFF002905, 0xFFE0FFE4, 0xFF4CD964),
            new Preset(ThemeColorDark.DARK_YELLOW, 0xFF282900, 0xFFFFFFE0, 0xFFFFD60A),
            new Preset(ThemeColorDark.DARK_ORANGE, 0xFF291800, 0xFFFFF0E0, 0xFFFF9F0A),
            new Preset(ThemeColorDark.DARK_RED, 0xFF290000, 0xFFFFE0E0, 0xFFFF453A),
            new Preset(null, 0xFF2E3440, 0xFFECEFF4, 0xFF88C0D0), // Nord.
            new Preset(null, 0xFF002B36, 0xFFEEE8D5, 0xFFCB4B16), // Solarized.
    };

    private static final Preset[] LIGHT_PRESETS = {
            new Preset(ThemeColorLight.WHITE, Color.WHITE, Color.BLACK, RED),
            new Preset(ThemeColorLight.APP_DEFAULT, Color.WHITE, Color.BLACK, RED),
            new Preset(ThemeColorLight.CATPPUCCIN_LATTE, 0xFFE6E9EF, 0xFF4C4F69, 0xFFD20F39),
            new Preset(ThemeColorLight.LIGHT_BLUE, 0xFFD1E0FF, 0xFF0A1A3A, 0xFF2F5FD0),
            new Preset(ThemeColorLight.LIGHT_PINK, 0xFFFCCFF3, 0xFF3A0030, 0xFFC2185B),
            new Preset(ThemeColorLight.LIGHT_GREEN, 0xFFCCFFCC, 0xFF0A2A0F, 0xFF2E7D32),
            new Preset(ThemeColorLight.LIGHT_YELLOW, 0xFFFDFFCC, 0xFF2A2A00, 0xFF8A6D00),
            new Preset(ThemeColorLight.LIGHT_ORANGE, 0xFFFFE6CC, 0xFF3A1F00, 0xFFC25E00),
            new Preset(ThemeColorLight.LIGHT_RED, 0xFFFFD6D6, 0xFF3A0000, 0xFFC62828),
            new Preset(null, 0xFFECEFF4, 0xFF2E3440, 0xFF5E81AC), // Nord.
            new Preset(null, 0xFFFDF6E3, 0xFF073642, 0xFFCB4B16), // Solarized.
    };

    public ThemeColorPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        init();
    }

    public ThemeColorPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    public ThemeColorPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public ThemeColorPreference(Context context) {
        super(context);
        init();
    }

    private void init() {
        setPersistent(false);
    }

    @Override
    protected void onClick() {
        try {
            new ThemeDialog(getContext()).show();
        } catch (Exception ex) {
            Logger.printException(() -> "showDialog failure", ex);
        }
    }

    @Nullable
    private static Activity findActivity(Context context) {
        while (context instanceof ContextWrapper) {
            if (context instanceof Activity activity) return activity;
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }

    /**
     * The values being picked and the views that show them.
     */
    private final class ThemeDialog {
        private final Context context;
        private final boolean customSupported = ThemeColorPatch.isCustomColorSupported();
        private final boolean backgroundSelectable = ThemeColorPatch.isThemeColorSelectable();
        // An app without a light theme of its own is inverted for one.
        private final boolean invertedLight = ThemeFilterPatch.isInvertAvailable();
        private final boolean textSelectable = ThemeColorPatch.isTextColorSelectable();
        private boolean invert = invertedLight && SharedYouTubeSettings.MUSIC_LIGHT_THEME.get();

        private final ThemeColor[] listed = {
                SharedYouTubeSettings.THEME_COLOR_DARK.get(),
                SharedYouTubeSettings.THEME_COLOR_LIGHT.get()
        };
        private final int[] customs;
        private final int[] foregrounds;
        private final int[] accents;
        // The system color each role of each theme follows, or null where it has a color of its own.
        private final String[][] systemColors;
        // The color of each listed background, which is resolved with a context of its own.
        private final Map<ThemeColor, Integer> listedColors = new HashMap<>();

        private int editedTheme;
        private int selectedRole = BACKGROUND;
        private boolean updatingFields;

        @Nullable
        private final View previewWindow;
        @Nullable
        private View dialogWindow;
        // The views that show colors as they are, under the filter of the dialog.
        private final List<View> unfilteredViews = new ArrayList<>();

        private final LinearLayout content;
        @Nullable
        private final Switch invertSwitch;
        private final Button darkButton;
        private final Button lightButton;
        private final LinearLayout presetRow;
        private final LinearLayout roleRow;
        private final View[] roleItems = new View[3];
        private final View[] roleDots = new View[3];
        private final TextView[] roleTitles = new TextView[3];
        @Nullable
        private final Switch systemSwitch;
        private final ColorPickerView picker;
        private final EditText hexField;

        ThemeDialog(Context context) {
            this.context = context;
            customs = savedColors(CUSTOM_SETTINGS);
            foregrounds = savedColors(FOREGROUND_SETTINGS);
            accents = savedColors(ACCENT_SETTINGS);
            systemColors = new String[][]{
                    {null, null},
                    savedSystemColors(FOREGROUND_SETTINGS),
                    savedSystemColors(ACCENT_SETTINGS)
            };
            editedTheme = (invertedLight ? !invert : ThemeColorPatch.isDarkTheme()) ? DARK : LIGHT;

            content = new LinearLayout(context);
            content.setOrientation(LinearLayout.VERTICAL);

            if (invertedLight) {
                invertSwitch = CustomDialog.createSwitch(context, str("morphe_music_light_theme_title"), invert);
                invertSwitch.setOnCheckedChangeListener((button, checked) -> {
                    invert = checked;
                    editTheme(checked ? LIGHT : DARK);
                });
                content.addView(invertSwitch);
            } else {
                invertSwitch = null;
            }

            darkButton = CustomDialog.createButton(context, str("morphe_theme_colors_dark"), () -> editTheme(DARK));
            lightButton = CustomDialog.createButton(context, str("morphe_theme_colors_light"), () -> editTheme(LIGHT));
            content.addView(CustomDialog.createButtonRow(context, darkButton, lightButton));

            HorizontalScrollView presetScroll = new HorizontalScrollView(context);
            presetScroll.setHorizontalScrollBarEnabled(false);
            presetRow = new LinearLayout(context);
            presetRow.setOrientation(LinearLayout.HORIZONTAL);
            presetRow.setPadding(0, Dim.dp8, 0, Dim.dp8);
            presetScroll.addView(presetRow);
            content.addView(presetScroll);
            unfilteredViews.add(presetRow);

            roleRow = new LinearLayout(context);
            roleRow.setOrientation(LinearLayout.HORIZONTAL);
            for (int role = 0; role < 3; role++) {
                LinearLayout item = new LinearLayout(context);
                item.setOrientation(LinearLayout.VERTICAL);
                item.setGravity(Gravity.CENTER_HORIZONTAL);
                item.setPadding(0, Dim.dp8, 0, Dim.dp8);

                View dot = new View(context);
                item.addView(dot, new LinearLayout.LayoutParams(Dim.dp32, Dim.dp32));
                roleDots[role] = dot;
                unfilteredViews.add(dot);

                TextView title = CustomDialog.createSecondaryText(context, str(ROLE_TITLE_KEYS[role]), 13);
                title.setGravity(Gravity.CENTER);
                item.addView(title);
                roleTitles[role] = title;

                final int clickedRole = role;
                item.setOnClickListener(v -> {
                    selectedRole = clickedRole;
                    showSelected();
                });
                roleItems[role] = item;
                roleRow.addView(item, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            }
            content.addView(roleRow);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                systemSwitch = CustomDialog.createSwitch(context, str("morphe_theme_colors_system"), false);
                systemSwitch.setOnCheckedChangeListener((button, checked) -> {
                    if (updatingFields) return;
                    setSystemColor(checked ? SYSTEM_COLORS[selectedRole][editedTheme] : null);
                    showSelected();
                });
                content.addView(systemSwitch);
            } else {
                systemSwitch = null;
            }

            picker = new ColorPickerView(context);
            LinearLayout.LayoutParams pickerParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0);
            pickerParams.topMargin = Dim.dp8;
            content.addView(picker, pickerParams);
            unfilteredViews.add(picker);

            hexField = CustomDialog.createEditText(context);
            hexField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                    | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            hexField.setTypeface(Typeface.MONOSPACE);
            LinearLayout.LayoutParams hexParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            hexParams.topMargin = Dim.dp8;
            content.addView(hexField, hexParams);

            picker.setOnColorChangedListener(color -> {
                if (updatingFields || selectedColor() == color) return;
                pickColor(color);
                updatingFields = true;
                hexField.setText(ColorPickerPreference.getColorString(color, false));
                updatingFields = false;
                updatePreview();
            });

            hexField.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                }

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                }

                @Override
                public void afterTextChanged(Editable edit) {
                    if (updatingFields) return;
                    // The cleaned text is only hex digits, so a complete one is always a color.
                    final String text = ColorPickerPreference.cleanupColorCodeString(edit.toString(), false);
                    if (text.length() != ColorPickerPreference.COLOR_STRING_LENGTH_WITHOUT_ALPHA) return;

                    final int color = Color.parseColor(text);
                    pickColor(color);
                    updatingFields = true;
                    picker.setColor(color);
                    updatingFields = false;
                    updatePreview();
                }
            });

            Activity activity = findActivity(context);
            previewWindow = activity == null ? null : activity.getWindow().getDecorView();
        }

        private int[] savedColors(StringSetting[] settings) {
            return new int[]{
                    parseColor(context, settings[DARK]),
                    parseColor(context, settings[LIGHT])
            };
        }

        private String[] savedSystemColors(StringSetting[] settings) {
            return new String[]{
                    systemColorOf(settings[DARK]),
                    systemColorOf(settings[LIGHT])
            };
        }

        @Nullable
        private String systemColorOf(StringSetting setting) {
            final String value = setting.get();
            return ThemeColorPatch.isSystemColor(value) && ThemeColorPatch.getSystemColor(context, value) != null
                    ? value
                    : null;
        }

        /**
         * Makes the selected role follow a system color, or keep the color it shows now if null.
         */
        private void setSystemColor(@Nullable String systemColor) {
            if (systemColor != null) {
                pickColor(systemColor(systemColor));
            }
            systemColors[selectedRole][editedTheme] = systemColor;
        }

        void show() {
            CustomDialog dialog = new CustomDialog.Builder(context)
                    .setTitle(getTitle())
                    .setOkButton(this::save)
                    .setCancelButton()
                    .setNeutralButton(str("morphe_settings_reset_color"), this::reset)
                    .keepOpenOnNeutralClick()
                    .build();
            dialog.addScrollableContent(content);

            Dialog window = dialog.getDialog();
            window.setOnDismissListener(d -> {
                if (previewWindow != null) {
                    ThemeFilterPatch.restoreWindowMatrix(previewWindow);
                }
            });
            dialog.show();

            Window shownWindow = window.getWindow();
            if (shownWindow != null) {
                dialogWindow = shownWindow.getDecorView();
            }
            showSelected();
        }

        private void editTheme(int theme) {
            editedTheme = theme;
            showSelected();
        }

        /**
         * If a role has a color in the edited theme: the background is a resource, which a patch option can set
         * for good.
         */
        private boolean hasRole(int role) {
            return switch (role) {
                case BACKGROUND -> backgroundSelectable;
                case FOREGROUND -> textSelectable;
                default -> true;
            };
        }

        /**
         * If the light theme is the inverted dark one, which has no resources of its own: its background is
         * white or a color of its own.
         */
        private boolean isInvertedLight(int theme) {
            return invertedLight && theme == LIGHT;
        }

        @ColorInt
        private int background(int theme) {
            ThemeColor color = listed[theme];
            if (isInvertedLight(theme)) {
                return color.isCustom() ? customs[theme] : Color.WHITE;
            }
            return color.isCustom() && customSupported
                    ? customs[theme]
                    : listedColor(color, theme);
        }

        /**
         * The preview asks for it with every change of a color, so each is resolved once.
         */
        @ColorInt
        private int listedColor(ThemeColor color, int theme) {
            return listedColors.computeIfAbsent(color, listedColor ->
                    ThemeColorPatch.getThemeColor(context, theme == DARK, ((Enum<?>) listedColor).ordinal()));
        }

        @ColorInt
        private int foreground(int theme) {
            if (textSelectable) return foregrounds[theme];
            return theme == DARK ? Color.WHITE : Color.BLACK;
        }

        @ColorInt
        private int roleColor(int role) {
            return switch (role) {
                case BACKGROUND -> background(editedTheme);
                case FOREGROUND -> foreground(editedTheme);
                default -> accents[editedTheme];
            };
        }

        @ColorInt
        private int selectedColor() {
            return roleColor(selectedRole);
        }

        private void pickColor(@ColorInt int color) {
            switch (selectedRole) {
                case BACKGROUND -> pickBackground(color);
                case FOREGROUND -> foregrounds[editedTheme] = color;
                default -> accents[editedTheme] = color;
            }
            systemColors[selectedRole][editedTheme] = null;
        }

        private void pickBackground(@ColorInt int color) {
            customs[editedTheme] = color;
            listed[editedTheme] = editedTheme == DARK ? ThemeColorDark.CUSTOM : ThemeColorLight.CUSTOM;
        }

        private void applyPreset(Preset preset) {
            if (preset.listed() != null) {
                listed[editedTheme] = preset.listed();
            } else {
                pickBackground(preset.background());
            }
            if (hasRole(FOREGROUND)) {
                foregrounds[editedTheme] = preset.foreground();
                systemColors[FOREGROUND][editedTheme] = preset.systemForeground();
            }
            accents[editedTheme] = preset.accent();
            systemColors[ACCENT][editedTheme] = preset.systemAccent();
        }

        /**
         * The presets of the edited theme, which need a background that can be picked.
         */
        private List<Preset> presets() {
            List<Preset> presets = new ArrayList<>();
            if (!hasRole(BACKGROUND)) return presets;

            final boolean dark = editedTheme == DARK;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                presets.addAll(dark ? materialYouDarkPresets() : materialYouLightPresets());
            }
            presets.addAll(List.of(dark ? DARK_PRESETS : LIGHT_PRESETS));

            List<Preset> available = new ArrayList<>();
            for (Preset preset : presets) {
                if (isInvertedLight(editedTheme) && preset.listed() != ThemeColorLight.WHITE) {
                    if (preset.listed() == ThemeColorLight.APP_DEFAULT) continue;
                    preset = new Preset(null, preset.background(), preset.foreground(), preset.accent(),
                            preset.systemForeground(), preset.systemAccent());
                }
                // A background of its own needs an overlay of the app.
                if (preset.listed() != null || customSupported) {
                    available.add(preset);
                }
            }
            return available;
        }

        /**
         * The Material You backgrounds of the app, with the text and the accent of the same palette.
         */
        @RequiresApi(api = Build.VERSION_CODES.S)
        private List<Preset> materialYouDarkPresets() {
            final String text = SYSTEM_COLORS[FOREGROUND][DARK];
            final String accent = SYSTEM_COLORS[ACCENT][DARK];
            return List.of(
                    materialYouPreset(ThemeColorDark.MATERIAL_YOU_PURE_BLACK, Color.BLACK, text, accent),
                    materialYouPreset(ThemeColorDark.MATERIAL_YOU_NEUTRAL,
                            context.getColor(android.R.color.system_neutral1_900), text, accent),
                    materialYouPreset(ThemeColorDark.MATERIAL_YOU_PRIMARY,
                            context.getColor(android.R.color.system_accent1_800), text, accent),
                    materialYouPreset(ThemeColorDark.MATERIAL_YOU_SECONDARY,
                            context.getColor(android.R.color.system_accent2_800), text,
                            "@android:color/system_accent2_200"),
                    materialYouPreset(ThemeColorDark.MATERIAL_YOU_TERTIARY,
                            context.getColor(android.R.color.system_accent3_800), text,
                            "@android:color/system_accent3_200")
            );
        }

        @RequiresApi(api = Build.VERSION_CODES.S)
        private List<Preset> materialYouLightPresets() {
            final String text = SYSTEM_COLORS[FOREGROUND][LIGHT];
            final String accent = SYSTEM_COLORS[ACCENT][LIGHT];
            return List.of(
                    materialYouPreset(ThemeColorLight.MATERIAL_YOU_WHITE, Color.WHITE, text, accent),
                    materialYouPreset(ThemeColorLight.MATERIAL_YOU_NEUTRAL,
                            context.getColor(android.R.color.system_neutral1_100), text, accent),
                    materialYouPreset(ThemeColorLight.MATERIAL_YOU_PRIMARY,
                            context.getColor(android.R.color.system_accent1_200), text, accent),
                    materialYouPreset(ThemeColorLight.MATERIAL_YOU_SECONDARY,
                            context.getColor(android.R.color.system_accent2_200), text,
                            "@android:color/system_accent2_600"),
                    materialYouPreset(ThemeColorLight.MATERIAL_YOU_TERTIARY,
                            context.getColor(android.R.color.system_accent3_200), text,
                            "@android:color/system_accent3_600")
            );
        }

        private Preset materialYouPreset(ThemeColor listed, @ColorInt int background, String systemText,
                                         String systemAccent) {
            return new Preset(listed, background, systemColor(systemText), systemColor(systemAccent),
                    systemText, systemAccent);
        }

        @ColorInt
        private int systemColor(String systemColor) {
            Integer color = ThemeColorPatch.getSystemColor(context, systemColor);
            return color == null ? Color.BLACK : color;
        }

        /**
         * The background a preset gives the theme that is edited.
         */
        @ColorInt
        private int presetBackground(Preset preset) {
            if (preset.listed() == null || isInvertedLight(editedTheme)) return preset.background();
            return listedColor(preset.listed(), editedTheme);
        }

        private void showSelected() {
            int roles = 0;
            for (int role = 0; role < 3; role++) {
                final boolean shown = hasRole(role);
                roleItems[role].setVisibility(shown ? View.VISIBLE : View.GONE);
                if (shown) roles++;
            }
            // A single role has nothing to choose from.
            roleRow.setVisibility(roles > 1 ? View.VISIBLE : View.GONE);
            if (!hasRole(selectedRole)) {
                selectedRole = ACCENT;
            }

            final String systemColor = systemColors[selectedRole][editedTheme];
            if (systemSwitch != null) {
                systemSwitch.setVisibility(selectedRole == BACKGROUND ? View.GONE : View.VISIBLE);
                updatingFields = true;
                systemSwitch.setChecked(systemColor != null);
                updatingFields = false;
            }

            // Without an overlay of the app the picker cannot give the background a color of its own.
            // A system color comes from the wallpaper, so there is nothing to pick.
            final boolean pickable = (selectedRole != BACKGROUND || customSupported) && systemColor == null;
            picker.setVisibility(pickable ? View.VISIBLE : View.GONE);
            hexField.setVisibility(pickable ? View.VISIBLE : View.GONE);

            final int color = selectedColor();
            updatingFields = true;
            if (picker.getColor() != color) {
                picker.setColor(color);
            }
            hexField.setText(ColorPickerPreference.getColorString(color, false));
            updatingFields = false;

            presetRow.removeAllViews();
            List<Preset> presets = presets();
            presetRow.setVisibility(presets.isEmpty() ? View.GONE : View.VISIBLE);
            for (Preset preset : presets) {
                View dot = new View(context);
                final int background = presetBackground(preset);
                final int foreground = hasRole(FOREGROUND) ? preset.foreground() : foreground(editedTheme);
                final boolean selected = background == background(editedTheme)
                        && foreground == foreground(editedTheme)
                        && preset.accent() == accents[editedTheme]
                        && (!hasRole(FOREGROUND)
                        || Objects.equals(preset.systemForeground(), systemColors[FOREGROUND][editedTheme]))
                        && Objects.equals(preset.systemAccent(), systemColors[ACCENT][editedTheme]);
                dot.setBackground(new PresetDrawable(background, foreground, preset.accent(), selected));
                dot.setOnClickListener(v -> {
                    applyPreset(preset);
                    showSelected();
                });
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(Dim.dp48, Dim.dp48);
                params.setMarginEnd(Dim.dp8);
                presetRow.addView(dot, params);
            }

            updatePreview();
        }

        /**
         * The windows shown now are taken to the picked colors of the edited theme, as the resources do after the
         * restart, and then inverted for an inverted light theme, as the filter does. The accent is a color the
         * app hands over, which only the app shows.
         */
        private void updatePreview() {
            final boolean inverted = isInvertedLight(editedTheme);
            float[] matrix = ThemeFilterPatch.createWindowMatrix(
                    ThemeUtils.getAppBackgroundColor(), ThemeUtils.getAppForegroundColor(),
                    inverted ? ThemeFilterPatch.darkThemeColorOf(background(LIGHT)) : background(editedTheme),
                    inverted ? ThemeFilterPatch.darkThemeColorOf(foreground(LIGHT)) : foreground(editedTheme));
            float[] inversion = inverted ? ThemeFilterPatch.createWindowMatrix(true, false) : null;
            if (inversion != null) {
                ColorMatrix combined = new ColorMatrix();
                if (matrix != null) combined.set(matrix);
                combined.postConcat(new ColorMatrix(inversion));
                matrix = combined.getArray();
            }

            if (previewWindow != null) {
                ThemeFilterPatch.setWindowMatrix(previewWindow, matrix);
            }

            // Text too close to the background would leave no readable dialog to pick another color with.
            float[] inverse = matrix == null ? null : ThemeFilterPatch.invertMatrix(matrix);
            final boolean readable = contrast(background(editedTheme), foreground(editedTheme)) >= MIN_PREVIEW_CONTRAST;
            float[] dialogMatrix = inverse != null && readable ? matrix : null;
            if (dialogWindow != null) {
                ThemeFilterPatch.setWindowMatrix(dialogWindow, dialogMatrix);
            }
            for (View view : unfilteredViews) {
                ThemeFilterPatch.setLayerMatrix(view, dialogMatrix == null ? null : inverse);
            }

            for (int role = 0; role < 3; role++) {
                // The dialog shows the picked background itself, so a ring of the text tells the dot apart.
                GradientDrawable dot = ColorDot.createColorDotDrawable(roleColor(role));
                dot.setStroke(Dim.dp1, foreground(editedTheme));
                ColorDot.applyDot(roleDots[role], dot, true);
                roleTitles[role].setAlpha(role == selectedRole ? 1 : 0.5f);
            }
            CustomDialog.setButtonColors(darkButton, editedTheme == DARK);
            CustomDialog.setButtonColors(lightButton, editedTheme == LIGHT);
        }

        private void reset() {
            listed[DARK] = SharedYouTubeSettings.THEME_COLOR_DARK.defaultValue;
            listed[LIGHT] = SharedYouTubeSettings.THEME_COLOR_LIGHT.defaultValue;
            for (int theme = DARK; theme <= LIGHT; theme++) {
                customs[theme] = Color.parseColor(CUSTOM_SETTINGS[theme].defaultValue);
                foregrounds[theme] = Color.parseColor(FOREGROUND_SETTINGS[theme].defaultValue);
                accents[theme] = Color.parseColor(ACCENT_SETTINGS[theme].defaultValue);
                systemColors[FOREGROUND][theme] = null;
                systemColors[ACCENT][theme] = null;
            }
            if (invertSwitch != null) {
                invertSwitch.setChecked(false);
            }
            showSelected();
        }

        private void save() {
            boolean changed = false;
            if (invertedLight) {
                changed = invert != SharedYouTubeSettings.MUSIC_LIGHT_THEME.get();
                SharedYouTubeSettings.MUSIC_LIGHT_THEME.save(invert);
            }

            ThemeColorDark dark = (ThemeColorDark) listed[DARK];
            changed |= dark != SharedYouTubeSettings.THEME_COLOR_DARK.get();
            SharedYouTubeSettings.THEME_COLOR_DARK.save(dark);
            ThemeColorLight light = (ThemeColorLight) listed[LIGHT];
            changed |= light != SharedYouTubeSettings.THEME_COLOR_LIGHT.get();
            SharedYouTubeSettings.THEME_COLOR_LIGHT.save(light);

            for (int theme = DARK; theme <= LIGHT; theme++) {
                changed |= saveColor(CUSTOM_SETTINGS[theme], customs[theme], null);
                changed |= saveColor(FOREGROUND_SETTINGS[theme], foregrounds[theme], systemColors[FOREGROUND][theme]);
                changed |= saveColor(ACCENT_SETTINGS[theme], accents[theme], systemColors[ACCENT][theme]);
            }

            if (changed) {
                AbstractPreferenceFragment.setRestartNeeded();
            }
            notifyChanged();
        }
    }

    /**
     * The lowest contrast of text and background that the dialog itself is previewed with, the WCAG one
     * for large text.
     */
    private static final double MIN_PREVIEW_CONTRAST = 3;

    private static double contrast(@ColorInt int first, @ColorInt int second) {
        final double a = Color.luminance(first) + 0.05;
        final double b = Color.luminance(second) + 0.05;
        return Math.max(a, b) / Math.min(a, b);
    }

    @ColorInt
    private static int parseColor(Context context, StringSetting setting) {
        try {
            final String value = setting.get();
            if (ThemeColorPatch.isSystemColor(value)) {
                Integer color = ThemeColorPatch.getSystemColor(context, value);
                if (color != null) return color;
                return Color.parseColor(setting.defaultValue);
            }
            return Color.parseColor(value);
        } catch (Exception ex) {
            Logger.printException(() -> "Invalid theme color: " + setting.get(), ex);
            return Color.parseColor(setting.defaultValue);
        }
    }

    /**
     * @param systemColor The system color the setting follows, or null to save the color itself.
     * @return If the color changed.
     */
    private static boolean saveColor(StringSetting setting, @ColorInt int color, @Nullable String systemColor) {
        final String value = systemColor != null ? systemColor : ColorPickerPreference.getColorString(color, false);
        final boolean changed = !value.equalsIgnoreCase(setting.get());
        setting.save(value);
        return changed;
    }

    /**
     * A circle of the background, with a ring of the text color and a dot of the accent. The selected one
     * has an outer ring inside its own bounds, which the row of presets would clip outside of them.
     */
    private static final class PresetDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int background;
        private final int foreground;
        private final int accent;
        private final boolean selected;

        PresetDrawable(@ColorInt int background, @ColorInt int foreground, @ColorInt int accent,
                       boolean selected) {
            this.background = background;
            this.foreground = foreground;
            this.accent = accent;
            this.selected = selected;
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            final float cx = getBounds().exactCenterX();
            final float cy = getBounds().exactCenterY();
            float radius = Math.min(getBounds().width(), getBounds().height()) / 2f;
            if (selected) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Dim.dp2);
                paint.setColor(ThemeUtils.getDialogTextColor());
                canvas.drawCircle(cx, cy, radius - Dim.dp1, paint);
                paint.setStyle(Paint.Style.FILL);
                radius -= Dim.dp4;
            }
            paint.setColor(foreground);
            canvas.drawCircle(cx, cy, radius, paint);
            paint.setColor(background);
            canvas.drawCircle(cx, cy, radius * 0.9f, paint);
            paint.setColor(accent);
            canvas.drawCircle(cx, cy, radius * 0.25f, paint);
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
