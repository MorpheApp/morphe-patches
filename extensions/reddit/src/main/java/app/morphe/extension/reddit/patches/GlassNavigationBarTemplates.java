/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import androidx.annotation.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

import app.morphe.extension.reddit.patches.GlassNavigationBarPatch.GlassColor;
import app.morphe.extension.reddit.patches.GlassNavigationBarPatch.GlassStrength;
import app.morphe.extension.reddit.patches.GlassNavigationBarPatch.GlassStyle;
import app.morphe.extension.reddit.patches.GlassNavigationBarPatch.GlassTemplate;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.settings.Setting;

/**
 * Presets for the glass navigation bar settings and {@link Settings#HIGH_CONTRAST_NAVIGATION_BUTTONS}.
 */
public final class GlassNavigationBarTemplates {

    private record TemplateValues(
            GlassColor color,
            GlassStyle style,
            int opacity,
            GlassStrength strength,
            int blur,
            boolean roundEnds,
            int height,
            int width,
            int position,
            boolean showLabels,
            boolean searchButton,
            boolean highContrastButtons
    ) {}

    private record ControlledSetting<T>(
            Setting<T> setting,
            Function<TemplateValues, T> value,
            BooleanSupplier supported
    ) {
        ControlledSetting(Setting<T> setting, Function<TemplateValues, T> value) {
            this(setting, value, () -> true);
        }

        boolean isSupported() {
            return supported.getAsBoolean();
        }

        void apply(TemplateValues values) {
            setting.save(value.apply(values));
        }

        boolean matches(TemplateValues values) {
            return Objects.equals(setting.get(), value.apply(values));
        }
    }

    private static final TemplateValues IOS_VALUES = new TemplateValues(
            GlassColor.AUTO,
            GlassStyle.FROSTED,
            60,
            GlassStrength.CLEAR,
            60,
            true,
            100,
            90,
            16,
            true,
            true,
            false
    );

    private static final TemplateValues MATERIAL_VALUES = new TemplateValues(
            GlassColor.AUTO,
            GlassStyle.TINTED,
            100,
            GlassStrength.SOLID,
            60,
            false,
            115,
            100,
            0,
            true,
            false,
            true
    );

    private static final TemplateValues ONE_UI_VALUES = new TemplateValues(
            GlassColor.AUTO,
            GlassStyle.FROSTED,
            80,
            GlassStrength.BALANCED,
            80,
            false,
            100,
            100,
            0,
            true,
            false,
            false
    );

    private static final TemplateValues COLOR_OS_VALUES = new TemplateValues(
            GlassColor.AUTO,
            GlassStyle.FROSTED,
            75,
            GlassStrength.BALANCED,
            70,
            true,
            90,
            85,
            12,
            false,
            false,
            false
    );

    private static final List<ControlledSetting<?>> CONTROLLED_SETTINGS = List.of(
            new ControlledSetting<>(Settings.GLASS_NAVIGATION_BAR, values -> true),
            new ControlledSetting<>(Settings.GLASS_NAVIGATION_BAR_COLOR, TemplateValues::color),
            new ControlledSetting<>(Settings.GLASS_NAVIGATION_BAR_STYLE, TemplateValues::style),
            new ControlledSetting<>(Settings.GLASS_NAVIGATION_BAR_OPACITY, TemplateValues::opacity),
            new ControlledSetting<>(Settings.GLASS_NAVIGATION_BAR_STRENGTH, TemplateValues::strength),
            new ControlledSetting<>(Settings.GLASS_NAVIGATION_BAR_BLUR, TemplateValues::blur),
            new ControlledSetting<>(Settings.GLASS_NAVIGATION_BAR_ROUND_ENDS, TemplateValues::roundEnds),
            new ControlledSetting<>(Settings.GLASS_NAVIGATION_BAR_HEIGHT, TemplateValues::height),
            new ControlledSetting<>(Settings.GLASS_NAVIGATION_BAR_WIDTH, TemplateValues::width),
            new ControlledSetting<>(Settings.GLASS_NAVIGATION_BAR_POSITION, TemplateValues::position),
            new ControlledSetting<>(Settings.GLASS_NAVIGATION_BAR_SHOW_LABELS, TemplateValues::showLabels),
            new ControlledSetting<>(
                    Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON,
                    TemplateValues::searchButton,
                    GlassNavigationBarPatch::isSearchButtonSupported
            ),
            new ControlledSetting<>(
                    Settings.HIGH_CONTRAST_NAVIGATION_BUTTONS,
                    TemplateValues::highContrastButtons,
                    HighContrastNavigationButtonsPatch::isPatchIncluded
            )
    );

    private static boolean applying;

    private GlassNavigationBarTemplates() {
    }

    /**
     * Applies the given template's values to all controlled settings.
     */
    public static void apply(@Nullable GlassTemplate template) {
        if (template == null || template == GlassTemplate.CUSTOM) {
            return;
        }

        // Ignore synchronous SharedPreferences change callbacks triggered by our own saves.
        applying = true;
        try {
            if (template == GlassTemplate.REDDIT) {
                for (ControlledSetting<?> entry : CONTROLLED_SETTINGS) {
                    if (entry.isSupported()) {
                        entry.setting.resetToDefault();
                    }
                }
                return;
            }

            TemplateValues values = valuesFor(template);
            if (values == null) {
                return;
            }
            for (ControlledSetting<?> entry : CONTROLLED_SETTINGS) {
                if (entry.isSupported()) {
                    entry.apply(values);
                }
            }
        } finally {
            applying = false;
        }
    }

    /**
     * @return Whether all controlled settings currently match the given template.
     */
    public static boolean matches(@Nullable GlassTemplate template) {
        if (template == null) {
            return false;
        }
        if (template == GlassTemplate.CUSTOM) {
            return true;
        }
        if (template == GlassTemplate.REDDIT) {
            for (ControlledSetting<?> entry : CONTROLLED_SETTINGS) {
                if (entry.isSupported() && !entry.setting.isSetToDefault()) {
                    return false;
                }
            }
            return true;
        }

        TemplateValues values = valuesFor(template);
        if (values == null) {
            return false;
        }
        for (ControlledSetting<?> entry : CONTROLLED_SETTINGS) {
            if (entry.isSupported() && !entry.matches(values)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Applies the chosen template or switches the template to {@link GlassTemplate#CUSTOM}
     * when a controlled setting diverges from it.
     */
    public static void onSettingChanged(@Nullable String key) {
        if (applying || key == null) {
            return;
        }

        if (Settings.GLASS_NAVIGATION_BAR_TEMPLATE.key.equals(key)) {
            apply(Settings.GLASS_NAVIGATION_BAR_TEMPLATE.get());
            return;
        }

        GlassTemplate template = Settings.GLASS_NAVIGATION_BAR_TEMPLATE.get();
        if (template == GlassTemplate.CUSTOM) {
            return;
        }

        if (isControlledSettingKey(key) && !matches(template)) {
            Settings.GLASS_NAVIGATION_BAR_TEMPLATE.save(GlassTemplate.CUSTOM);
        }
    }

    @Nullable
    private static TemplateValues valuesFor(GlassTemplate template) {
        return switch (template) {
            case IOS -> IOS_VALUES;
            case MATERIAL -> MATERIAL_VALUES;
            case ONE_UI -> ONE_UI_VALUES;
            case COLOR_OS -> COLOR_OS_VALUES;
            case CUSTOM, REDDIT -> null;
        };
    }

    private static boolean isControlledSettingKey(String key) {
        for (ControlledSetting<?> entry : CONTROLLED_SETTINGS) {
            if (entry.isSupported() && entry.setting.key.equals(key)) {
                return true;
            }
        }
        return false;
    }
}
