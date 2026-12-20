/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original first edition code:
 * https://gitlab.com/ReVanced/revanced-patches/-/commit/584b00fd87f83504b8886e4f3f674f8c3943cd91
 * https://gitlab.com/ReVanced/revanced-patches/-/commit/2e9d6959c94df7588b9e34b18770e9f437e91926
 * https://gitlab.com/ReVanced/revanced-patches/-/commit/ece8076f7cefd752b97515014bc50fe4fd80171e
 * https://gitlab.com/ReVanced/revanced-patches/-/commit/2b62fc2224c42da024fd64602346ff30613517c0
 * https://gitlab.com/ReVanced/revanced-patches/-/commit/a426e2af5086367a2a1fee83abbbd2ea230bda06
 * https://gitlab.com/ReVanced/revanced-patches/-/commit/584b00fd87f83504b8886e4f3f674f8c3943cd91
 * https://gitlab.com/ReVanced/revanced-patches/-/commit/14a8f4fb96f5e2a4bc264a54115e0870b1a1ffa8
 * https://github.com/MorpheApp/morphe-patches/commit/f5371ca998c019609c2b5558b3408ab1fec065c8
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.settings.preference;

import static app.morphe.extension.shared.ResourceUtils.getIdentifierOrThrow;
import static app.morphe.extension.shared.StringRef.str;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.preference.EditTextPreference;
import android.preference.PreferenceManager;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.EditText;
import android.widget.LinearLayout;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;

import java.util.Locale;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.ui.ColorDot;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * A custom preference for selecting a color via a hexadecimal code or a color picker dialog.
 * Extends {@link EditTextPreference} to display a colored dot in the widget area,
 * reflecting the currently selected color. The dot is dimmed when the preference is disabled.
 */
@SuppressWarnings({"unused", "deprecation"})
public class ColorPickerPreference extends EditTextPreference implements SettingPreference {
    /** Length of a valid color string of format #RRGGBB (without alpha) or #AARRGGBB (with alpha). */
    public static final int COLOR_STRING_LENGTH_WITHOUT_ALPHA = 7;
    public static final int COLOR_STRING_LENGTH_WITH_ALPHA = 9;

    /** Matches everything that is not a hex number/letter. */
    private static final Pattern PATTERN_NOT_HEX = Pattern.compile("[^0-9A-Fa-f]");

    /** Alpha for dimming when the preference is disabled. */
    public static final float DISABLED_ALPHA = 0.5f; // 50%

    /** View displaying a colored dot in the widget area. */
    private View widgetColorDot;

    /** Dialog View displaying a colored dot for the selected color preview in the dialog. */
    private View dialogColorDot;

    /** Current color, including alpha channel if opacity slider is enabled. */
    @ColorInt
    private int currentColor;

    /** Associated setting for storing the color value. */
    private StringSetting colorSetting;

    /** Dialog TextWatcher for the EditText to monitor color input changes. */
    private TextWatcher colorTextWatcher;

    /** Dialog color picker view. */
    protected ColorPickerView dialogColorPickerView;

    /** Whether the opacity slider is enabled. */
    private boolean opacitySliderEnabled = false;

    /** Runs if the next dialog closes without a color saved by its OK button. */
    @Nullable
    private Runnable onNextDialogCancelled;

    public static final int ID_PREFERENCE_COLOR_DOT =
            getIdentifierOrThrow(ResourceType.ID, "preference_color_dot");
    public static final int LAYOUT_MORPHE_COLOR_DOT_WIDGET =
            getIdentifierOrThrow(ResourceType.LAYOUT, "morphe_color_dot_widget");

    /**
     * Removes non-valid hex characters, converts to all uppercase,
     * and adds # character to the start if not present.
     */
    public static String cleanupColorCodeString(String colorString, boolean includeAlpha) {
        String result = "#" + PATTERN_NOT_HEX.matcher(colorString)
                .replaceAll("").toUpperCase(Locale.ROOT);

        int maxLength = includeAlpha ? COLOR_STRING_LENGTH_WITH_ALPHA : COLOR_STRING_LENGTH_WITHOUT_ALPHA;
        if (result.length() < maxLength) {
            return result;
        }

        return result.substring(0, maxLength);
    }

    /**
     * @param color Color, with or without alpha channel.
     * @param includeAlpha Whether to include the alpha channel in the output string.
     * @return #RRGGBB or #AARRGGBB hex color string
     */
    public static String getColorString(@ColorInt int color, boolean includeAlpha) {
        // Must not be the locale of the device, which formats the digits of some languages with
        // non ASCII characters, and Color.parseColor() would then reject the saved color.
        if (includeAlpha) {
            return String.format(Locale.US, "#%08X", color);
        }
        color = color & 0x00FFFFFF; // Mask to strip alpha.
        return String.format(Locale.US, "#%06X", color);
    }

    /**
     * Enables or disables the opacity slider in the color picker dialog.
     */
    public void setOpacitySliderEnabled(boolean enabled) {
        this.opacitySliderEnabled = enabled;
    }

    /**
     * Runs once if the next dialog closes without a color saved by its OK button,
     * such as with its cancel button, the back gesture or a touch outside of it.
     */
    public void setOnNextDialogCancelled(@Nullable Runnable onCancelled) {
        this.onNextDialogCancelled = onCancelled;
    }

    public ColorPickerPreference(Context context) {
        super(context);
        init();
    }

    /**
     * Uses the title and summary declared for the setting key.
     */
    public ColorPickerPreference(Context context, StringSetting setting) {
        super(context);
        setKey(setting.key);
        init();

        setTitle(str(setting.key + "_title"));
        String summaryKey = setting.key + "_summary";
        if (ResourceUtils.getStringIdentifier(summaryKey) != 0) {
            setSummary(str(summaryKey));
        }
    }

    public ColorPickerPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public ColorPickerPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    /**
     * Initializes the preference by setting up the EditText, loading the color, and set the widget layout.
     */
    private void init() {
        if (getKey() != null) {
            colorSetting = (StringSetting) Setting.getSettingFromPath(getKey());
            if (colorSetting == null) {
                Logger.printException(() -> "Could not find color setting for: " + getKey());
            } else {
                // The setting saves the value.
                setPersistent(false);
            }
        } else {
            Logger.printDebug(() -> "initialized without key, settings will be loaded later");
        }

        EditText editText = getEditText();
        editText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editText.setAutofillHints((String) null);

        // Set the widget layout to a custom layout containing the colored dot.
        setWidgetLayoutResource(LAYOUT_MORPHE_COLOR_DOT_WIDGET);
    }

    @Override
    protected void onAttachedToHierarchy(PreferenceManager preferenceManager) {
        super.onAttachedToHierarchy(preferenceManager);
        updateFromSetting();
    }

    @Override
    public void updateFromSetting() {
        if (colorSetting != null) {
            setText(colorSetting.get());
            setEnabled(colorSetting.isAvailable());
        }
    }

    /**
     * Sets the selected color and updates the UI and settings.
     */
    @Override
    public void setText(String colorString) {
        try {
            Logger.printDebug(() -> "setText: " + colorString);
            super.setText(colorString);

            currentColor = Color.parseColor(colorString);
            if (colorSetting != null) {
                String newColor = getColorString(currentColor, opacitySliderEnabled);
                if (colorSetting.rebootApp && !newColor.equals(colorSetting.get())) {
                    AbstractPreferenceFragment.setRestartNeeded();
                }
                colorSetting.save(newColor);
            }
            updateDialogColorDot();
            updateWidgetColorDot();
        } catch (IllegalArgumentException ex) {
            // This code is reached if the user pastes settings JSON with an invalid color
            // since this preference is updated with the new setting text.
            Logger.printDebug(() -> "Parse color error: " + colorString, ex);
            Utils.showToastShort(str("morphe_settings_color_invalid"));
            setText(colorSetting.resetToDefault());
        } catch (Exception ex) {
            Logger.printException(() -> "setText failure: " + colorString, ex);
        }
    }

    /**
     * Creates a TextWatcher to monitor changes in the EditText for color input.
     */
    private TextWatcher createColorTextWatcher(ColorPickerView colorPickerView) {
        return new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable edit) {
                try {
                    String colorString = edit.toString();
                    String sanitizedColorString = cleanupColorCodeString(colorString, opacitySliderEnabled);
                    if (!sanitizedColorString.equals(colorString)) {
                        edit.replace(0, colorString.length(), sanitizedColorString);
                        return;
                    }

                    int expectedLength = opacitySliderEnabled
                            ? COLOR_STRING_LENGTH_WITH_ALPHA
                            : COLOR_STRING_LENGTH_WITHOUT_ALPHA;
                    if (sanitizedColorString.length() != expectedLength) {
                        return;
                    }

                    final int newColor = Color.parseColor(colorString);
                    if (currentColor != newColor) {
                        Logger.printDebug(() -> "afterTextChanged: " + sanitizedColorString);
                        currentColor = newColor;
                        updateDialogColorDot();
                        updateWidgetColorDot();
                        colorPickerView.setColor(newColor);
                    }
                } catch (Exception ex) {
                    // Should never be reached since input is validated before using.
                    Logger.printException(() -> "afterTextChanged failure", ex);
                }
            }
        };
    }

    /**
     * Hook for subclasses to handle the Neutral button click.
     */
    protected void onDialogNeutralClicked() {
        // Default implementation.
        try {
            final int defaultColor = Color.parseColor(colorSetting.defaultValue);
            dialogColorPickerView.setColor(defaultColor);
        } catch (Exception ex) {
            Logger.printException(() -> "Reset button failure", ex);
        }
    }

    /**
     * @return If the dialog uses {@link Dialog#setCanceledOnTouchOutside(boolean)}.
     */
    protected boolean cancelDialogOnTouchOutside() {
        return false;
    }

    @Override
    protected void showDialog(Bundle state) {
        Context context = getContext();

        // Create content container for all dialog views.
        LinearLayout contentContainer = new LinearLayout(context);
        contentContainer.setOrientation(LinearLayout.VERTICAL);

        // Color picker view, it measures its own height.
        dialogColorPickerView = new ColorPickerView(context);
        dialogColorPickerView.setOpacitySliderEnabled(opacitySliderEnabled);
        dialogColorPickerView.setColor(currentColor);
        contentContainer.addView(dialogColorPickerView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0));

        // Horizontal layout for preview and EditText.
        LinearLayout inputLayout = new LinearLayout(context);
        inputLayout.setOrientation(LinearLayout.HORIZONTAL);
        inputLayout.setGravity(Gravity.CENTER_VERTICAL);

        dialogColorDot = new View(context);
        LinearLayout.LayoutParams previewParams = new LinearLayout.LayoutParams(Dim.dp20,Dim.dp20);
        previewParams.setMargins(Dim.dp16, 0, Dim.dp10, 0);
        dialogColorDot.setLayoutParams(previewParams);
        inputLayout.addView(dialogColorDot);
        updateDialogColorDot();

        EditText editText = getEditText();
        ViewParent parent = editText.getParent();
        if (parent instanceof ViewGroup parentViewGroup) {
            parentViewGroup.removeView(editText);
        }
        editText.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        ));
        String currentColorString = getColorString(currentColor, opacitySliderEnabled);
        editText.setText(currentColorString);
        editText.setSelection(currentColorString.length());
        editText.setTypeface(Typeface.MONOSPACE);
        colorTextWatcher = createColorTextWatcher(dialogColorPickerView);
        editText.addTextChangedListener(colorTextWatcher);
        inputLayout.addView(editText);

        // Add a dummy view to take up remaining horizontal space,
        // otherwise it will show an oversize underlined text view.
        View paddingView = new View(context);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.MATCH_PARENT,
                1f
        );
        paddingView.setLayoutParams(params);
        inputLayout.addView(paddingView);

        contentContainer.addView(inputLayout);

        final int originalColor = currentColor;
        final Runnable onCancelled = onNextDialogCancelled;
        onNextDialogCancelled = null;
        final boolean[] saved = {false};
        CustomDialog customDialog = new CustomDialog.Builder(context)
                .setTitle(getTitle() != null ? getTitle().toString() : str("morphe_settings_color_picker_title"))
                .setOkButton(() -> {
                    try {
                        String colorString = editText.getText().toString();
                        int expectedLength = opacitySliderEnabled
                                ? COLOR_STRING_LENGTH_WITH_ALPHA
                                : COLOR_STRING_LENGTH_WITHOUT_ALPHA;
                        if (colorString.length() != expectedLength) {
                            Utils.showToastShort(str("morphe_settings_color_invalid"));
                            setText(getColorString(originalColor, opacitySliderEnabled));
                            return;
                        }
                        setText(colorString);
                        saved[0] = true;
                    } catch (Exception ex) {
                        // Should never happen due to a bad color string,
                        // since the text is validated and fixed while the user types.
                        Logger.printException(() -> "OK button failure", ex);
                    }
                })
                .setCancelButton(() -> {
                    try {
                        setText(getColorString(originalColor, opacitySliderEnabled));
                    } catch (Exception ex) {
                        Logger.printException(() -> "Cancel button failure", ex);
                    }
                })
                .setNeutralButton(str("morphe_settings_reset_color"), this::onDialogNeutralClicked)
                .keepOpenOnNeutralClick()
                .build();

        customDialog.addScrollableContent(contentContainer);

        // Set up color picker listener with debouncing.
        // Add listener last to prevent callbacks from set calls above.
        dialogColorPickerView.setOnColorChangedListener(color -> {
            // Check if it actually changed, since this callback
            // can be caused by updates in afterTextChanged().
            if (currentColor == color) {
                return;
            }

            String updatedColorString = getColorString(color, opacitySliderEnabled);
            Logger.printDebug(() -> "onColorChanged: " + updatedColorString);
            currentColor = color;
            editText.setText(updatedColorString);
            editText.setSelection(updatedColorString.length());

            updateDialogColorDot();
            updateWidgetColorDot();
        });

        // Configure and show the dialog.
        Dialog dialog = customDialog.getDialog();
        dialog.setCanceledOnTouchOutside(cancelDialogOnTouchOutside());
        if (onCancelled != null) {
            dialog.setOnDismissListener(dialogInterface -> {
                if (!saved[0]) {
                    onCancelled.run();
                }
            });
        }
        dialog.show();
    }

    @Override
    protected void onDialogClosed(boolean positiveResult) {
        super.onDialogClosed(positiveResult);

        if (colorTextWatcher != null) {
            getEditText().removeTextChangedListener(colorTextWatcher);
            colorTextWatcher = null;
        }

        dialogColorDot = null;
        dialogColorPickerView = null;
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        updateWidgetColorDot();
    }

    @Override
    protected void onBindView(View view) {
        super.onBindView(view);

        widgetColorDot = view.findViewById(ID_PREFERENCE_COLOR_DOT);
        updateWidgetColorDot();
    }

    private void updateWidgetColorDot() {
        if (widgetColorDot == null) return;

        ColorDot.applyColorDot(
                widgetColorDot,
                currentColor,
                widgetColorDot.isEnabled()
        );
    }

    private void updateDialogColorDot() {
        if (dialogColorDot == null) return;

        ColorDot.applyColorDot(
                dialogColorDot,
                currentColor,
                true
        );
    }
}
