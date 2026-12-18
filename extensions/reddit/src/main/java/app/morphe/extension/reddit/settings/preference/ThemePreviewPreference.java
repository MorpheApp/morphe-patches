/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6649
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.preference.Preference;
import android.preference.PreferenceManager;
import android.preference.SwitchPreference;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

import app.morphe.extension.reddit.patches.ColorizeCommentIndentLinesPatch;
import app.morphe.extension.reddit.patches.ColorizeCommentIndentLinesPatch.CommentLinePalette;
import app.morphe.extension.reddit.patches.ThemeColorPreset;
import app.morphe.extension.reddit.patches.ThemePatch;
import app.morphe.extension.reddit.patches.ThemePatch.ThemeAccent;
import app.morphe.extension.reddit.patches.ThemePatch.ThemeBackground;
import app.morphe.extension.reddit.patches.ThemePreview;
import app.morphe.extension.reddit.patches.ThemePreview.Part;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.EnumSetting;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.settings.preference.ColorPickerPreference;
import app.morphe.extension.shared.settings.preference.ColorPickerView;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.settings.preference.SettingsChangeListener;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

@SuppressWarnings("deprecation")
public final class ThemePreviewPreference extends Preference {

    private static final String INDENT_OFF_VALUE = "OFF";
    private static final int TRACK_ALPHA = 0x24;
    private static final double MIN_CONTRAST = 4.5;
    private static final double DARK_LUMINANCE = 0.5;
    private static final float DIVIDER_BLEND = 0.14f;
    private static final int DEFAULT_RING_GREY = 0xFF8E9399;
    private static final int[] RAINBOW_COLORS = {
            0xFFFF0000, 0xFFFFFF00, 0xFF00FF00, 0xFF00FFFF,
            0xFF0000FF, 0xFFFF00FF, 0xFFFF0000
    };

    private record ColorPair(EnumSetting<?> enumSetting, StringSetting colorSetting, Enum<?> customValue) {
    }

    private static final ColorPair[] COLOR_PAIRS = {
            new ColorPair(Settings.THEME_LIGHT, Settings.THEME_LIGHT_COLOR, ThemeBackground.CUSTOM),
            new ColorPair(Settings.THEME_LIGHT_CANVAS, Settings.THEME_LIGHT_CANVAS_COLOR, ThemeBackground.CUSTOM),
            new ColorPair(Settings.THEME_LIGHT_SECONDARY, Settings.THEME_LIGHT_SECONDARY_COLOR, ThemeBackground.CUSTOM),
            new ColorPair(Settings.THEME_DARK, Settings.THEME_DARK_COLOR, ThemeBackground.CUSTOM),
            new ColorPair(Settings.THEME_DARK_CANVAS, Settings.THEME_DARK_CANVAS_COLOR, ThemeBackground.CUSTOM),
            new ColorPair(Settings.THEME_DARK_SECONDARY, Settings.THEME_DARK_SECONDARY_COLOR, ThemeBackground.CUSTOM),
            new ColorPair(Settings.THEME_ACCENT, Settings.THEME_ACCENT_COLOR, ThemeAccent.CUSTOM)
    };
    private static final Setting<?>[] PLAIN_SETTINGS = {
            Settings.THEME_MATERIAL_YOU_STRENGTH,
            Settings.THEME_LOGO
    };
    private static final Enum<?>[] INITIAL_PAIR_ENUMS = capturePairEnums();
    private static final String[] INITIAL_PAIR_COLORS = capturePairColors();
    private static final Object[] INITIAL_PLAIN_VALUES = capturePlainValues();

    static final View.AccessibilityDelegate CHECKABLE_DELEGATE = new View.AccessibilityDelegate() {
        @Override
        public void onInitializeAccessibilityNodeInfo(@NonNull View host, @NonNull AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(host, info);
            info.setClassName(RadioButton.class.getName());
            info.setCheckable(true);
            info.setChecked(host.isSelected());
        }
    };

    private enum Role {
        CANVAS(Part.CANVAS, "morphe_theme_role_canvas", "morphe_theme_role_canvas_hint",
                Settings.THEME_LIGHT_CANVAS, Settings.THEME_LIGHT_CANVAS_COLOR,
                Settings.THEME_DARK_CANVAS, Settings.THEME_DARK_CANVAS_COLOR),
        BACKGROUND(Part.BACKGROUND, "morphe_theme_role_background", "morphe_theme_role_background_hint",
                Settings.THEME_LIGHT, Settings.THEME_LIGHT_COLOR,
                Settings.THEME_DARK, Settings.THEME_DARK_COLOR),
        BOXES(Part.BOXES, "morphe_theme_role_boxes", "morphe_theme_role_boxes_hint",
                Settings.THEME_LIGHT_SECONDARY, Settings.THEME_LIGHT_SECONDARY_COLOR,
                Settings.THEME_DARK_SECONDARY, Settings.THEME_DARK_SECONDARY_COLOR),
        ACCENT(Part.ACCENT, "morphe_theme_role_accent", "morphe_theme_role_accent_hint",
                null, Settings.THEME_ACCENT_COLOR,
                null, Settings.THEME_ACCENT_COLOR);

        final Part part;
        final String titleKey;
        final String hintKey;
        @Nullable
        final EnumSetting<ThemeBackground> lightEnum;
        final StringSetting lightCustom;
        @Nullable
        final EnumSetting<ThemeBackground> darkEnum;
        final StringSetting darkCustom;

        Role(Part part, String titleKey, String hintKey,
             @Nullable EnumSetting<ThemeBackground> lightEnum, StringSetting lightCustom,
             @Nullable EnumSetting<ThemeBackground> darkEnum, StringSetting darkCustom) {
            this.part = part;
            this.titleKey = titleKey;
            this.hintKey = hintKey;
            this.lightEnum = lightEnum;
            this.lightCustom = lightCustom;
            this.darkEnum = darkEnum;
            this.darkCustom = darkCustom;
        }

        EnumSetting<ThemeBackground> enumSetting(boolean dark) {
            EnumSetting<ThemeBackground> setting = dark ? darkEnum : lightEnum;
            if (setting == null) {
                throw new IllegalStateException("No background setting for " + name());
            }
            return setting;
        }

        StringSetting customSetting(boolean dark) {
            return dark ? darkCustom : lightCustom;
        }

        String title() {
            return str(titleKey);
        }

        String hint() {
            return str(hintKey);
        }
    }

    private record ChipViews(LinearLayout container, SwatchView dot, TextView title, TextView subtitle) {
    }

    private record Swatch(String label, @ColorInt int color, boolean selected, SwatchView.Mode mode, Runnable onClick) {
    }

    private boolean darkMode = Utils.isDarkModeEnabled();
    private Role selectedRole = Role.CANVAS;
    private boolean linked = computeInitialLinked();
    private boolean showStock;
    private boolean updatingLinkedSwitch;
    private boolean updatingColorPicker;
    @Nullable
    private Role builtPickerRole;
    private boolean builtPickerDarkMode;
    @Nullable
    private Role syncedPickerRole;
    private boolean syncedPickerDarkMode;
    @Nullable
    private Integer lastEmittedPickerColor;

    @Nullable
    private Consumer<Boolean> onDarkModeChangeListener;
    @Nullable
    private TextView comparePill;
    @Nullable
    private TextView lightButton;
    @Nullable
    private TextView darkButton;
    @Nullable
    private ThemePreview preview;

    private final Map<Role, ChipViews> chips = new EnumMap<>(Role.class);
    @Nullable
    private LinearLayout pickerPanel;
    @Nullable
    private TextView pickerTitle;
    @Nullable
    private TextView pickerHint;
    @Nullable
    private FrameLayout resetRoleButton;
    @Nullable
    private TextView resetRoleLabel;
    @Nullable
    private LinearLayout linkedRow;
    @Nullable
    private Switch linkedSwitch;
    @Nullable
    private TextView linkedLabel;
    @Nullable
    private TextView wallpaperHeader;
    @Nullable
    private LinearLayout wallpaperRow;
    @Nullable
    private TextView colorsHeader;
    @Nullable
    private LinearLayout colorsRow;
    @Nullable
    private ColorPickerView colorPicker;
    @Nullable
    private TextView readabilityStrip;
    @Nullable
    private TextView resetAllButton;

    private final List<SwatchView> wallpaperSwatches = new ArrayList<>();
    private final List<SwatchView> colorSwatches = new ArrayList<>();

    private final Runnable refreshAll = this::updateAll;
    private final SettingsChangeListener listener = new SettingsChangeListener(() -> {
        if (preview != null) {
            // A preset or wallpaper change updates multiple settings at once.
            preview.removeCallbacks(refreshAll);
            preview.post(refreshAll);
        }
    });

    public ThemePreviewPreference(Context context) {
        super(context);
        setKey("morphe_theme_preview");
        setPersistent(false);
        setSelectable(false);
    }

    public boolean isDarkMode() {
        return darkMode;
    }

    public void setOnDarkModeChangeListener(@Nullable Consumer<Boolean> listener) {
        this.onDarkModeChangeListener = listener;
    }

    @Override
    protected void onAttachedToHierarchy(PreferenceManager preferenceManager) {
        super.onAttachedToHierarchy(preferenceManager);
        listener.register();
    }

    @Override
    protected void onPrepareForRemoval() {
        super.onPrepareForRemoval();
        showStock = false;
        if (preview != null) {
            preview.removeCallbacks(refreshAll);
            preview.setShowStock(false);
        }
        listener.unregister();
    }

    @SuppressLint({"MissingSuperCall", "ClickableViewAccessibility"})
    @Override
    protected View onCreateView(ViewGroup parent) {
        Context context = getContext();

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPaddingRelative(Dim.dp16, Dim.dp8, Dim.dp16, Dim.dp12);

        try {
            container.addView(createPreviewHeader(context), lp(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            preview = new ThemePreview(context);
            preview.setDarkMode(darkMode);
            preview.setSelectedPart(selectedRole.part);
            preview.setOnPartClickListener(this::onPartClick);
            LinearLayout.LayoutParams previewParams = lp(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            previewParams.topMargin = Dim.dp8;
            container.addView(preview, previewParams);

            LinearLayout chipsGrid = createChipsGrid(context);
            LinearLayout.LayoutParams chipsParams = lp(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            chipsParams.topMargin = Dim.dp12;
            container.addView(chipsGrid, chipsParams);

            pickerPanel = createPickerPanel(context);
            LinearLayout.LayoutParams pickerParams = lp(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pickerParams.topMargin = Dim.dp12;
            container.addView(pickerPanel, pickerParams);

            LinearLayout footer = createFooter(context);
            LinearLayout.LayoutParams footerParams = lp(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            footerParams.topMargin = Dim.dp8;
            container.addView(footer, footerParams);

            builtPickerRole = null;
            syncedPickerRole = null;
            lastEmittedPickerColor = null;
            updateAll();
        } catch (Exception ex) {
            Logger.printException(() -> "onCreateView failure", ex);
        }

        return container;
    }

    @Override
    protected void onBindView(View view) {
        super.onBindView(view);
        updateAll();
    }

    @SuppressLint("ClickableViewAccessibility")
    private LinearLayout createPreviewHeader(Context context) {
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView label = new TextView(context);
        label.setText(str("morphe_theme_preview_title"));
        label.setTextSize(13);
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        label.setTextColor(getTextColor());
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        labelParams.setMarginEnd(Dim.dp8);
        header.addView(label, labelParams);

        FrameLayout compareWrapper = new FrameLayout(context);
        compareWrapper.setMinimumHeight(Dim.dp(44));
        compareWrapper.setContentDescription(str("morphe_theme_compare"));
        comparePill = new TextView(context);
        comparePill.setText(str("morphe_theme_compare"));
        comparePill.setTextSize(12);
        comparePill.setSingleLine(true);
        comparePill.setEllipsize(TextUtils.TruncateAt.END);
        comparePill.setPadding(Dim.dp12, Dim.dp6, Dim.dp12, Dim.dp6);
        comparePill.setGravity(Gravity.CENTER);
        compareWrapper.addView(comparePill, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        compareWrapper.setOnTouchListener((v, event) -> {
            try {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                    setShowStock(true);
                    return true;
                }
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    v.getParent().requestDisallowInterceptTouchEvent(false);
                    setShowStock(false);
                    return true;
                }
            } catch (Exception ex) {
                Logger.printException(() -> "compare touch failure", ex);
            }
            return false;
        });
        LinearLayout.LayoutParams compareParams = lp(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        compareParams.setMarginEnd(Dim.dp8);
        header.addView(compareWrapper, compareParams);

        LinearLayout switchTrack = new LinearLayout(context);
        switchTrack.setOrientation(LinearLayout.HORIZONTAL);
        switchTrack.setPadding(Dim.dp4, Dim.dp4, Dim.dp4, Dim.dp4);
        switchTrack.setBackground(CustomDialog.createRoundedBackground(
                22, Utils.withAlpha(getSecondaryColor(), TRACK_ALPHA)));

        lightButton = createSwitchOption(context, str("morphe_theme_preview_light"), false);
        darkButton = createSwitchOption(context, str("morphe_theme_preview_dark"), true);
        switchTrack.addView(lightButton, lp(ViewGroup.LayoutParams.WRAP_CONTENT, Dim.dp36));
        switchTrack.addView(darkButton, lp(ViewGroup.LayoutParams.WRAP_CONTENT, Dim.dp36));
        header.addView(switchTrack, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        return header;
    }

    private TextView createSwitchOption(Context context, String label, boolean dark) {
        TextView option = new TextView(context);
        option.setText(label);
        option.setTextSize(13);
        option.setGravity(Gravity.CENTER);
        option.setSingleLine(true);
        option.setEllipsize(TextUtils.TruncateAt.END);
        option.setPadding(Dim.dp12, 0, Dim.dp12, 0);
        option.setOnClickListener(v -> setDarkMode(dark));
        option.setAccessibilityDelegate(CHECKABLE_DELEGATE);
        return option;
    }

    private LinearLayout createChipsGrid(Context context) {
        chips.clear();
        LinearLayout grid = new LinearLayout(context);
        grid.setOrientation(LinearLayout.VERTICAL);

        LinearLayout row1 = new LinearLayout(context);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.addView(createChip(context, Role.CANVAS), chipLayoutParams(false));
        row1.addView(createChip(context, Role.BACKGROUND), chipLayoutParams(true));
        grid.addView(row1, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout row2 = new LinearLayout(context);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.addView(createChip(context, Role.BOXES), chipLayoutParams(false));
        row2.addView(ThemePatch.isAccentSupported() ? createChip(context, Role.ACCENT) : new View(context),
                chipLayoutParams(true));
        LinearLayout.LayoutParams row2Params = lp(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        row2Params.topMargin = Dim.dp8;
        grid.addView(row2, row2Params);

        return grid;
    }

    private static LinearLayout.LayoutParams chipLayoutParams(boolean endColumn) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (endColumn) {
            params.setMarginStart(Dim.dp8);
        }
        return params;
    }

    private LinearLayout createChip(Context context, Role role) {
        LinearLayout chip = new LinearLayout(context);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setMinimumHeight(Dim.dp(56));
        chip.setPaddingRelative(Dim.dp12, Dim.dp8, Dim.dp12, Dim.dp8);
        chip.setClickable(true);
        chip.setFocusable(true);
        chip.setAccessibilityDelegate(CHECKABLE_DELEGATE);
        chip.setOnClickListener(v -> selectRole(role));

        SwatchView dot = new SwatchView(context, Dim.dp(30), Dim.dp(30));
        chip.addView(dot, lp(Dim.dp(30), Dim.dp(30)));

        LinearLayout textCol = new LinearLayout(context);
        textCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textColParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textColParams.setMarginStart(Dim.dp10);

        TextView title = new TextView(context);
        title.setText(role.title());
        title.setTextSize(13);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(title, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView subtitle = new TextView(context);
        subtitle.setTextSize(12);
        subtitle.setSingleLine(true);
        subtitle.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(subtitle, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        chip.addView(textCol, textColParams);
        chips.put(role, new ChipViews(chip, dot, title, subtitle));
        return chip;
    }

    @SuppressLint("ClickableViewAccessibility")
    private LinearLayout createPickerPanel(Context context) {
        LinearLayout panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(Dim.dp16, Dim.dp16, Dim.dp16, Dim.dp16);

        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout titleCol = new LinearLayout(context);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        pickerTitle = new TextView(context);
        pickerTitle.setTextSize(15);
        pickerTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titleCol.addView(pickerTitle, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        pickerHint = new TextView(context);
        pickerHint.setTextSize(12);
        LinearLayout.LayoutParams hintParams = lp(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hintParams.topMargin = Dim.dp2;
        titleCol.addView(pickerHint, hintParams);

        LinearLayout.LayoutParams titleColParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleColParams.setMarginEnd(Dim.dp8);
        header.addView(titleCol, titleColParams);

        resetRoleButton = new FrameLayout(context);
        resetRoleButton.setMinimumHeight(Dim.dp(44));
        resetRoleButton.setMinimumWidth(Dim.dp(44));
        resetRoleButton.setClickable(true);
        resetRoleButton.setFocusable(true);
        resetRoleButton.setOnClickListener(v -> resetSelectedRole());

        resetRoleLabel = new TextView(context);
        resetRoleLabel.setText(str("morphe_theme_picker_reset"));
        resetRoleLabel.setTextSize(12);
        resetRoleLabel.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        resetRoleLabel.setPadding(Dim.dp12, Dim.dp6, Dim.dp12, Dim.dp6);
        resetRoleLabel.setSingleLine(true);
        resetRoleButton.addView(resetRoleLabel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        header.addView(resetRoleButton, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        panel.addView(header, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        linkedRow = new LinearLayout(context);
        linkedRow.setOrientation(LinearLayout.HORIZONTAL);
        linkedRow.setGravity(Gravity.CENTER_VERTICAL);
        linkedRow.setMinimumHeight(Dim.dp(44));
        linkedRow.setClickable(true);
        linkedRow.setFocusable(true);

        linkedLabel = new TextView(context);
        linkedLabel.setText(str("morphe_theme_picker_linked"));
        linkedLabel.setTextSize(14);
        LinearLayout.LayoutParams linkedLabelParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        linkedLabelParams.setMarginEnd(Dim.dp12);
        linkedRow.addView(linkedLabel, linkedLabelParams);

        linkedSwitch = new Switch(context);
        linkedSwitch.setShowText(false);
        linkedSwitch.setFocusable(false);
        linkedSwitch.setClickable(false);
        linkedRow.addView(linkedSwitch, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        linkedRow.setOnClickListener(v -> {
            if (!updatingLinkedSwitch) {
                linked = !linked;
                updateAll();
            }
        });
        panel.addView(linkedRow, panelSectionParams());

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            wallpaperHeader = createSectionHeader(context, "morphe_theme_picker_wallpaper");
            panel.addView(wallpaperHeader, panelSectionParams());
            wallpaperRow = new LinearLayout(context);
            panel.addView(wrapHorizontalScroll(context, wallpaperRow), scrollParams());
        }

        colorsHeader = createSectionHeader(context, "morphe_theme_picker_colors");
        panel.addView(colorsHeader, panelSectionParams());
        colorsRow = new LinearLayout(context);
        panel.addView(wrapHorizontalScroll(context, colorsRow), scrollParams());

        colorPicker = new ColorPickerView(context);
        colorPicker.setOpacitySliderEnabled(false);
        colorPicker.setVisibility(View.GONE);
        colorPicker.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                v.getParent().requestDisallowInterceptTouchEvent(true);
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                v.getParent().requestDisallowInterceptTouchEvent(false);
            }
            return false;
        });
        colorPicker.setOnColorChangedListener(this::onInlineColorChanged);
        panel.addView(colorPicker, panelSectionParams());

        readabilityStrip = new TextView(context);
        readabilityStrip.setTextSize(12);
        readabilityStrip.setPadding(Dim.dp12, Dim.dp10, Dim.dp12, Dim.dp10);
        panel.addView(readabilityStrip, panelSectionParams());

        return panel;
    }

    private static TextView createSectionHeader(Context context, String stringKey) {
        TextView header = new TextView(context);
        header.setText(str(stringKey));
        header.setTextSize(12);
        header.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return header;
    }

    private static HorizontalScrollView wrapHorizontalScroll(Context context, LinearLayout row) {
        row.setOrientation(LinearLayout.HORIZONTAL);
        HorizontalScrollView scroll = new HorizontalScrollView(context);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.addView(row, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return scroll;
    }

    private static LinearLayout.LayoutParams scrollParams() {
        LinearLayout.LayoutParams params = lp(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = Dim.dp8;
        return params;
    }

    private static LinearLayout.LayoutParams panelSectionParams() {
        LinearLayout.LayoutParams params = lp(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = Dim.dp(14);
        return params;
    }

    private LinearLayout createFooter(Context context) {
        LinearLayout footer = new LinearLayout(context);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);

        resetAllButton = new TextView(context);
        resetAllButton.setText(str("morphe_theme_reset_all"));
        resetAllButton.setTextSize(14);
        resetAllButton.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        resetAllButton.setMinimumHeight(Dim.dp(44));
        resetAllButton.setGravity(Gravity.CENTER_VERTICAL);
        resetAllButton.setPaddingRelative(Dim.dp8, 0, Dim.dp8, 0);
        resetAllButton.setClickable(true);
        resetAllButton.setFocusable(true);
        resetAllButton.setOnClickListener(v -> confirmResetAll());
        footer.addView(resetAllButton, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        return footer;
    }

    private void setShowStock(boolean stock) {
        if (this.showStock == stock) {
            return;
        }
        this.showStock = stock;
        if (preview != null) {
            preview.setShowStock(stock);
        }
        updateComparePill();
    }

    private void setDarkMode(boolean dark) {
        if (darkMode == dark) {
            return;
        }
        darkMode = dark;
        if (preview != null) {
            preview.setDarkMode(dark);
        }
        if (onDarkModeChangeListener != null) {
            onDarkModeChangeListener.accept(dark);
        }
        updateAll();
    }

    private void selectRole(Role role) {
        if (role == Role.ACCENT && !ThemePatch.isAccentSupported()) {
            return;
        }
        selectedRole = role;
        if (preview != null) {
            preview.setSelectedPart(role.part);
        }
        updateAll();
    }

    private void updateAll() {
        try {
            if (preview != null) {
                preview.refresh();
                preview.setSelectedPart(selectedRole.part);
            }
            updateSwitchState();
            updateComparePill();
            updateChips();
            updatePickerPanel();
            updateFooter();
        } catch (Exception ex) {
            Logger.printException(() -> "updateAll failure", ex);
        }
    }

    private void updateComparePill() {
        if (comparePill == null) {
            return;
        }
        final int textColor = getTextColor();
        final int bgColor = RedditSettingsStyle.getSettingsBackgroundColor();
        final int dividerColor = getDividerColor(bgColor, textColor);
        comparePill.setText(str(showStock ? "morphe_theme_compare_active" : "morphe_theme_compare"));
        if (showStock) {
            comparePill.setTextColor(bgColor);
            comparePill.setBackground(CustomDialog.createRoundedBackground(18, textColor));
        } else {
            comparePill.setTextColor(textColor);
            comparePill.setBackground(createBorderedBackground(18, Color.TRANSPARENT, 1, dividerColor));
        }
    }

    private void updateSwitchState() {
        if (lightButton == null || darkButton == null) {
            return;
        }
        updateSwitchOption(lightButton, !darkMode);
        updateSwitchOption(darkButton, darkMode);
    }

    private static void updateSwitchOption(TextView option, boolean selected) {
        option.setSelected(selected);
        option.setTextColor(selected
                ? RedditSettingsStyle.getSettingsBackgroundColor()
                : getSecondaryColor());
        option.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        option.setBackground(selected
                ? CustomDialog.createRoundedBackground(18, getTextColor())
                : null);
    }

    private void updateChips() {
        if (preview == null || chips.isEmpty()) {
            return;
        }
        Context context = getContext();
        final int textColor = getTextColor();
        final int secondaryColor = getSecondaryColor();
        final int surface = getSurfaceColor();
        final int divider = getDividerColor(surface, textColor);

        for (Map.Entry<Role, ChipViews> entry : chips.entrySet()) {
            Role role = entry.getKey();
            ChipViews views = entry.getValue();
            boolean selected = role == selectedRole;

            views.container.setSelected(selected);
            views.container.setBackground(createBorderedBackground(
                    14, surface, selected ? 2 : 1, selected ? textColor : divider));
            views.title.setTextColor(textColor);
            views.subtitle.setTextColor(secondaryColor);

            if (isRoleDefault(role, darkMode)) {
                views.dot.setDefaultRing(divider);
            } else {
                int partColor = preview.getPartColor(role.part);
                views.dot.setColorFill(partColor, isCloseToSurface(partColor, surface) ? divider : Color.TRANSPARENT);
            }
            views.subtitle.setText(getRoleChoiceText(context, role, darkMode));
        }
    }

    private void updatePickerPanel() {
        if (pickerPanel == null || preview == null) {
            return;
        }
        Context context = getContext();
        final int textColor = getTextColor();
        final int secondaryColor = getSecondaryColor();
        final int surface = getSurfaceColor();
        final int divider = getDividerColor(surface, textColor);

        pickerPanel.setBackground(createBorderedBackground(14, surface, 1, divider));

        String roleName = selectedRole.title();
        if (pickerTitle != null) {
            String titleKey = (selectedRole == Role.ACCENT || linked)
                    ? "morphe_theme_picker_both"
                    : (darkMode ? "morphe_theme_picker_dark" : "morphe_theme_picker_light");
            pickerTitle.setText(str(titleKey, roleName));
            pickerTitle.setTextColor(textColor);
        }

        if (pickerHint != null) {
            pickerHint.setText(selectedRole.hint());
            pickerHint.setTextColor(secondaryColor);
        }

        if (resetRoleButton != null && resetRoleLabel != null) {
            boolean alreadyDefault = isResetButtonDisabled();
            resetRoleButton.setEnabled(!alreadyDefault);
            resetRoleButton.setAlpha(alreadyDefault ? 0.45f : 1f);
            resetRoleLabel.setTextColor(textColor);
            resetRoleLabel.setBackground(createBorderedBackground(18, Color.TRANSPARENT, 1, divider));
        }

        if (linkedRow != null && linkedSwitch != null && linkedLabel != null) {
            linkedRow.setVisibility(selectedRole == Role.ACCENT ? View.GONE : View.VISIBLE);
            linkedLabel.setTextColor(textColor);
            updatingLinkedSwitch = true;
            linkedSwitch.setChecked(linked);
            updatingLinkedSwitch = false;
            styleInlineSwitch(linkedSwitch, textColor, secondaryColor, divider);
        }

        if (wallpaperHeader != null) {
            wallpaperHeader.setTextColor(secondaryColor);
        }
        if (colorsHeader != null) {
            colorsHeader.setTextColor(secondaryColor);
        }

        List<Swatch> wpSwatches = wallpaperRow != null ? buildSwatches(context, true) : List.of();
        List<Swatch> colSwatches = colorsRow != null ? buildSwatches(context, false) : List.of();

        if (builtPickerRole != selectedRole || builtPickerDarkMode != darkMode) {
            if (wallpaperRow != null) {
                rebuildSwatchRow(context, wallpaperRow, wallpaperSwatches, wpSwatches);
            }
            if (colorsRow != null) {
                rebuildSwatchRow(context, colorsRow, colorSwatches, colSwatches);
            }
            builtPickerRole = selectedRole;
            builtPickerDarkMode = darkMode;
        }
        updateSwatchRow(wallpaperSwatches, wpSwatches, textColor, surface, divider);
        updateSwatchRow(colorSwatches, colSwatches, textColor, surface, divider);
        updateInlineColorPicker(context);
        updateReadabilityStrip(context);
    }

    private List<Swatch> buildSwatches(Context context, boolean wallpaper) {
        List<Swatch> list = new ArrayList<>();
        if (selectedRole == Role.ACCENT) {
            ThemeAccent current = Settings.THEME_ACCENT.get();
            if (wallpaper) {
                for (ThemeAccent accent : ThemeAccent.values()) {
                    if (accent.isMaterialYou() && accent.isAvailable()) {
                        list.add(accentSwatch(context, accent, accent == current));
                    }
                }
            } else {
                list.add(accentSwatch(context, ThemeAccent.APP_DEFAULT, current == ThemeAccent.APP_DEFAULT));
                for (ThemeAccent accent : ThemeAccent.values()) {
                    if (accent != ThemeAccent.APP_DEFAULT && !accent.isMaterialYou()
                            && accent != ThemeAccent.CUSTOM && accent.isAvailable()) {
                        list.add(accentSwatch(context, accent, accent == current));
                    }
                }
                list.add(accentSwatch(context, ThemeAccent.CUSTOM, current == ThemeAccent.CUSTOM));
            }
            return list;
        }

        ThemeBackground current = selectedRole.enumSetting(darkMode).get();
        if (!current.isAvailable(darkMode)) {
            current = ThemeBackground.APP_DEFAULT;
        }
        StringSetting customSetting = selectedRole.customSetting(darkMode);
        if (wallpaper) {
            for (ThemeBackground bg : ThemeBackground.values()) {
                if (bg.isMaterialYou() && bg.isAvailable(darkMode)) {
                    list.add(backgroundSwatch(context, bg, bg == current, customSetting));
                }
            }
        } else {
            list.add(backgroundSwatch(context, ThemeBackground.APP_DEFAULT,
                    current == ThemeBackground.APP_DEFAULT, customSetting));
            for (ThemeBackground bg : ThemeBackground.values()) {
                if (bg != ThemeBackground.APP_DEFAULT && !bg.isMaterialYou()
                        && bg != ThemeBackground.CUSTOM && bg.isAvailable(darkMode)) {
                    list.add(backgroundSwatch(context, bg, bg == current, customSetting));
                }
            }
            list.add(backgroundSwatch(context, ThemeBackground.CUSTOM,
                    current == ThemeBackground.CUSTOM, customSetting));
        }
        return list;
    }

    private Swatch backgroundSwatch(Context context, ThemeBackground bg, boolean selected, StringSetting customSetting) {
        SwatchView.Mode mode = swatchMode(bg == ThemeBackground.APP_DEFAULT, bg == ThemeBackground.CUSTOM);
        int color = mode == SwatchView.Mode.SOLID ? bg.getColor(context, darkMode, customSetting) : 0;
        if (mode == SwatchView.Mode.SOLID && selectedRole == Role.BOXES) {
            color = ThemePreview.getSecondarySwatchColor(color, darkMode);
        }
        return new Swatch(getBackgroundEntryName(bg, darkMode), color, selected, mode,
                () -> {
                    saveRole(selectedRole, bg);
                    updateAll();
                });
    }

    private Swatch accentSwatch(Context context, ThemeAccent accent, boolean selected) {
        SwatchView.Mode mode = swatchMode(accent == ThemeAccent.APP_DEFAULT, accent == ThemeAccent.CUSTOM);
        int color = mode == SwatchView.Mode.SOLID ? accent.getColor(context) : 0;
        return new Swatch(getAccentEntryName(accent), color, selected, mode,
                () -> {
                    saveAccent(accent);
                    updateAll();
                });
    }

    private static SwatchView.Mode swatchMode(boolean isDefault, boolean isCustom) {
        if (isDefault) {
            return SwatchView.Mode.DEFAULT_RING;
        }
        return isCustom ? SwatchView.Mode.RAINBOW_RING : SwatchView.Mode.SOLID;
    }

    private static void rebuildSwatchRow(Context context, LinearLayout row,
                                         List<SwatchView> target, List<Swatch> swatches) {
        row.removeAllViews();
        target.clear();
        for (Swatch swatch : swatches) {
            SwatchView view = new SwatchView(context, Dim.dp(44), Dim.dp(34));
            view.setContentDescription(swatch.label);
            view.setClickable(true);
            view.setFocusable(true);
            view.setAccessibilityDelegate(CHECKABLE_DELEGATE);
            view.setOnClickListener(v -> {
                try {
                    swatch.onClick.run();
                } catch (Exception ex) {
                    Logger.printException(() -> "swatch click failure", ex);
                }
            });
            LinearLayout.LayoutParams params = lp(Dim.dp(44), Dim.dp(44));
            if (!target.isEmpty()) {
                params.setMarginStart(Dim.dp10);
            }
            row.addView(view, params);
            target.add(view);
        }
    }

    private static void updateSwatchRow(List<SwatchView> views, List<Swatch> swatches,
                                        @ColorInt int textColor, @ColorInt int surface, @ColorInt int divider) {
        int count = Math.min(views.size(), swatches.size());
        for (int i = 0; i < count; i++) {
            SwatchView view = views.get(i);
            Swatch swatch = swatches.get(i);
            view.setSelected(swatch.selected);
            view.setSelectionState(swatch.selected, textColor);
            switch (swatch.mode) {
                case DEFAULT_RING -> view.setDefaultRing(divider);
                case RAINBOW_RING -> view.setRainbowRing();
                case SOLID -> view.setColorFill(
                        swatch.color, isCloseToSurface(swatch.color, surface) ? divider : Color.TRANSPARENT);
            }
        }
    }

    private void updateInlineColorPicker(Context context) {
        if (colorPicker == null) {
            return;
        }
        boolean isCustom;
        int color;
        if (selectedRole == Role.ACCENT) {
            isCustom = Settings.THEME_ACCENT.get() == ThemeAccent.CUSTOM;
            color = ThemeAccent.CUSTOM.getColor(context);
        } else {
            ThemeBackground bg = selectedRole.enumSetting(darkMode).get();
            isCustom = bg == ThemeBackground.CUSTOM;
            color = ThemeBackground.CUSTOM.getColor(context, darkMode, selectedRole.customSetting(darkMode));
        }

        colorPicker.setVisibility(isCustom ? View.VISIBLE : View.GONE);
        if (!isCustom) {
            syncedPickerRole = null;
            lastEmittedPickerColor = null;
            return;
        }

        boolean roleOrModeChanged = syncedPickerRole != selectedRole || syncedPickerDarkMode != darkMode;
        boolean savedDiffersFromEmitted = lastEmittedPickerColor == null || lastEmittedPickerColor != color;
        if (roleOrModeChanged || savedDiffersFromEmitted) {
            updatingColorPicker = true;
            try {
                colorPicker.setColor(color);
            } finally {
                updatingColorPicker = false;
            }
            syncedPickerRole = selectedRole;
            syncedPickerDarkMode = darkMode;
            lastEmittedPickerColor = color;
        }
    }

    private void updateReadabilityStrip(Context context) {
        if (readabilityStrip == null || preview == null) {
            return;
        }
        final double contrast;
        if (selectedRole == Role.ACCENT) {
            int accentColor = preview.getPartColor(Part.ACCENT) | 0xFF000000;
            int backgroundColor = preview.getPartColor(Part.BACKGROUND) | 0xFF000000;
            contrast = ColorUtils.calculateContrast(accentColor, backgroundColor);
        } else {
            int roleColor = getSelectedRoleRawColor(context) | 0xFF000000;
            int textColor = ColorUtils.calculateLuminance(roleColor) < DARK_LUMINANCE
                    ? Color.WHITE
                    : Color.BLACK;
            contrast = ColorUtils.calculateContrast(textColor, roleColor);
        }

        boolean good = contrast >= MIN_CONTRAST;
        String ratio = String.format(Locale.getDefault(), "%.1f", contrast);
        String key = good
                ? "morphe_theme_contrast_good"
                : (selectedRole == Role.ACCENT ? "morphe_theme_contrast_bad_accent" : "morphe_theme_contrast_bad");

        int surface = getSurfaceColor();
        boolean darkSurface = ColorUtils.calculateLuminance(surface) < DARK_LUMINANCE;
        int stripBg;
        int stripFg;
        if (good) {
            stripBg = darkSurface ? ColorUtils.blendARGB(surface, 0xFF4CAF50, 0.18f) : 0xFFE8F5E9;
            stripFg = darkSurface ? 0xFF81C784 : 0xFF1B5E20;
        } else {
            stripBg = darkSurface ? ColorUtils.blendARGB(surface, 0xFFF44336, 0.18f) : 0xFFFDECEA;
            stripFg = darkSurface ? 0xFFE57373 : 0xFFB71C1C;
        }

        readabilityStrip.setBackground(CustomDialog.createRoundedBackground(10, stripBg));
        readabilityStrip.setText(str(key, ratio));
        readabilityStrip.setTextColor(stripFg);
    }

    @ColorInt
    private int getSelectedRoleRawColor(Context context) {
        if (preview == null) {
            return Color.BLACK;
        }
        ThemeBackground bg = selectedRole.enumSetting(darkMode).get();
        if (bg == ThemeBackground.APP_DEFAULT || !bg.isAvailable(darkMode)) {
            return preview.getPartColor(selectedRole.part);
        }
        return bg.getColor(context, darkMode, selectedRole.customSetting(darkMode));
    }

    private void updateFooter() {
        if (resetAllButton != null) {
            boolean darkSurface = ColorUtils.calculateLuminance(
                    RedditSettingsStyle.getSettingsBackgroundColor()) < DARK_LUMINANCE;
            resetAllButton.setTextColor(darkSurface ? 0xFFF28B82 : 0xFFC62828);
        }
    }

    private static Enum<?>[] capturePairEnums() {
        Enum<?>[] values = new Enum<?>[COLOR_PAIRS.length];
        for (int i = 0; i < COLOR_PAIRS.length; i++) {
            values[i] = COLOR_PAIRS[i].enumSetting.get();
        }
        return values;
    }

    private static String[] capturePairColors() {
        String[] values = new String[COLOR_PAIRS.length];
        for (int i = 0; i < COLOR_PAIRS.length; i++) {
            values[i] = COLOR_PAIRS[i].colorSetting.get();
        }
        return values;
    }

    private static Object[] capturePlainValues() {
        Object[] values = new Object[PLAIN_SETTINGS.length];
        for (int i = 0; i < PLAIN_SETTINGS.length; i++) {
            values[i] = PLAIN_SETTINGS[i].get();
        }
        return values;
    }

    static boolean hasPendingChanges() {
        for (int i = 0; i < COLOR_PAIRS.length; i++) {
            ColorPair pair = COLOR_PAIRS[i];
            Enum<?> current = pair.enumSetting.get();
            if (!Objects.equals(current, INITIAL_PAIR_ENUMS[i])) {
                return true;
            }
            if (current == pair.customValue
                    && !Objects.equals(pair.colorSetting.get(), INITIAL_PAIR_COLORS[i])) {
                return true;
            }
        }
        for (int i = 0; i < PLAIN_SETTINGS.length; i++) {
            if (!Objects.equals(PLAIN_SETTINGS[i].get(), INITIAL_PLAIN_VALUES[i])) {
                return true;
            }
        }
        return false;
    }

    private void saveRole(Role role, ThemeBackground value) {
        boolean changed = false;
        EnumSetting<ThemeBackground> previewSetting = role.enumSetting(darkMode);
        if (previewSetting.get() != value) {
            previewSetting.save(value);
            changed = true;
        }
        if (linked) {
            EnumSetting<ThemeBackground> otherSetting = role.enumSetting(!darkMode);
            ThemeBackground otherValue = (!darkMode || value != ThemeBackground.PURE_BLACK)
                    ? value
                    : ThemeBackground.APP_DEFAULT;
            if (otherSetting.get() != otherValue) {
                otherSetting.save(otherValue);
                changed = true;
            }
            if (value == ThemeBackground.CUSTOM) {
                int currentColor = ThemeBackground.CUSTOM.getColor(
                        getContext(), darkMode, role.customSetting(darkMode));
                saveCustom(role, currentColor);
            }
        }
        if (changed) {
            AbstractPreferenceFragment.setRestartNeeded();
        }
    }

    private static void saveAccent(ThemeAccent value) {
        if (Settings.THEME_ACCENT.get() != value) {
            Settings.THEME_ACCENT.save(value);
            AbstractPreferenceFragment.setRestartNeeded();
        }
    }

    private void saveCustom(Role role, @ColorInt int color) {
        String hex = ColorPickerPreference.getColorString(color, false);
        if (role == Role.ACCENT) {
            if (!hex.equalsIgnoreCase(Settings.THEME_ACCENT_COLOR.get())) {
                Settings.THEME_ACCENT_COLOR.save(hex);
                AbstractPreferenceFragment.setRestartNeeded();
            }
            return;
        }

        boolean changed = false;
        StringSetting previewCustom = role.customSetting(darkMode);
        if (!hex.equalsIgnoreCase(previewCustom.get())) {
            previewCustom.save(hex);
            changed = true;
        }
        if (linked) {
            float[] hsl = new float[3];
            ColorUtils.colorToHSL(color | 0xFF000000, hsl);
            hsl[2] = 1f - hsl[2];
            String mirroredHex = ColorPickerPreference.getColorString(ColorUtils.HSLToColor(hsl), false);
            StringSetting otherCustom = role.customSetting(!darkMode);
            if (!mirroredHex.equalsIgnoreCase(otherCustom.get())) {
                otherCustom.save(mirroredHex);
                changed = true;
            }
            EnumSetting<ThemeBackground> otherEnum = role.enumSetting(!darkMode);
            if (otherEnum.get() != ThemeBackground.CUSTOM) {
                otherEnum.save(ThemeBackground.CUSTOM);
                changed = true;
            }
        }
        if (changed) {
            AbstractPreferenceFragment.setRestartNeeded();
        }
    }

    private void onInlineColorChanged(@ColorInt int color) {
        if (updatingColorPicker) {
            return;
        }
        try {
            lastEmittedPickerColor = color | 0xFF000000;
            saveCustom(selectedRole, color);
        } catch (Exception ex) {
            Logger.printException(() -> "onInlineColorChanged failure", ex);
        }
    }

    private void resetSelectedRole() {
        try {
            if (selectedRole == Role.ACCENT) {
                saveAccent(ThemeAccent.APP_DEFAULT);
            } else {
                saveRole(selectedRole, ThemeBackground.APP_DEFAULT);
            }
            updateAll();
        } catch (Exception ex) {
            Logger.printException(() -> "resetSelectedRole failure", ex);
        }
    }

    private void confirmResetAll() {
        try {
            new CustomDialog.Builder(getContext())
                    .setTitle(str("morphe_theme_reset_all_title"))
                    .setMessage(str("morphe_theme_reset_all_message"))
                    .setOkButton(() -> {
                        try {
                            if (!ThemeColorPreset.REDDIT.matches()) {
                                ThemeColorPreset.REDDIT.apply();
                                AbstractPreferenceFragment.setRestartNeeded();
                            }
                            updateAll();
                        } catch (Exception ex) {
                            Logger.printException(() -> "resetAll failure", ex);
                        }
                    })
                    .setCancelButton()
                    .show();
        } catch (Exception ex) {
            Logger.printException(() -> "confirmResetAll failure", ex);
        }
    }

    private void onPartClick(Part part, boolean dark) {
        try {
            switch (part) {
                case BACKGROUND -> selectRole(Role.BACKGROUND);
                case CANVAS -> selectRole(Role.CANVAS);
                case BOXES -> selectRole(Role.BOXES);
                case ACCENT -> {
                    if (ThemePatch.isAccentSupported()) {
                        selectRole(Role.ACCENT);
                    } else if (preview != null) {
                        preview.setSelectedPart(selectedRole.part);
                    }
                }
                case LOGO -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        toggleSwitchPreference(Settings.THEME_LOGO.key);
                    }
                    if (preview != null) {
                        preview.setSelectedPart(selectedRole.part);
                    }
                }
                case INDENT -> {
                    if (ColorizeCommentIndentLinesPatch.isPatchIncluded()) {
                        showIndentDialog();
                    } else if (preview != null) {
                        preview.setSelectedPart(selectedRole.part);
                    }
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onPartClick failure", ex);
        }
    }

    private void toggleSwitchPreference(String key) {
        if (findPreferenceInHierarchy(key) instanceof SwitchPreference switchPreference) {
            switchPreference.setChecked(!switchPreference.isChecked());
        } else {
            Settings.THEME_LOGO.save(!Settings.THEME_LOGO.get());
            AbstractPreferenceFragment.setRestartNeeded();
        }
    }

    private void showIndentDialog() {
        CommentLinePalette[] palettes = CommentLinePalette.values();
        CharSequence[] entries = new CharSequence[palettes.length + 1];
        CharSequence[] entryValues = new CharSequence[palettes.length + 1];
        entries[0] = str("morphe_theme_preview_indent_off");
        entryValues[0] = INDENT_OFF_VALUE;
        for (int i = 0; i < palettes.length; i++) {
            entries[i + 1] = str("morphe_colorize_comment_indent_lines_palette_entry_"
                    + palettes[i].name().toLowerCase(Locale.ROOT));
            entryValues[i + 1] = palettes[i].name();
        }

        String currentValue = Settings.COLORIZE_COMMENT_INDENT_LINES.get()
                ? Settings.COLORIZE_COMMENT_INDENT_LINES_PALETTE.get().name()
                : INDENT_OFF_VALUE;

        Dialog dialog = CustomDialogListPreference.createListDialog(
                getContext(),
                str("morphe_colorize_comment_indent_lines_title"),
                entries,
                entryValues,
                currentValue,
                position -> {
                    if (position == 0) {
                        Settings.COLORIZE_COMMENT_INDENT_LINES.save(false);
                    } else {
                        Settings.COLORIZE_COMMENT_INDENT_LINES_PALETTE.save(palettes[position - 1]);
                        Settings.COLORIZE_COMMENT_INDENT_LINES.save(true);
                    }
                }
        );
        dialog.setOnDismissListener(d -> {
            if (preview != null) {
                preview.setSelectedPart(selectedRole.part);
            }
        });
        dialog.show();
    }

    private boolean isResetButtonDisabled() {
        if (selectedRole == Role.ACCENT || !linked) {
            return isRoleDefault(selectedRole, darkMode);
        }
        return isRoleDefault(selectedRole, false) && isRoleDefault(selectedRole, true);
    }

    private static boolean isRoleDefault(Role role, boolean dark) {
        if (role == Role.ACCENT) {
            return Settings.THEME_ACCENT.get() == ThemeAccent.APP_DEFAULT;
        }
        ThemeBackground bg = role.enumSetting(dark).get();
        return bg == ThemeBackground.APP_DEFAULT || !bg.isAvailable(dark);
    }

    private static boolean computeInitialLinked() {
        return sameChoice(Settings.THEME_LIGHT.get(), Settings.THEME_DARK.get())
                && sameChoice(Settings.THEME_LIGHT_CANVAS.get(), Settings.THEME_DARK_CANVAS.get())
                && sameChoice(Settings.THEME_LIGHT_SECONDARY.get(), Settings.THEME_DARK_SECONDARY.get());
    }

    private static boolean sameChoice(ThemeBackground light, ThemeBackground dark) {
        return light == dark || (light == ThemeBackground.APP_DEFAULT && dark == ThemeBackground.PURE_BLACK);
    }

    private static String getRoleChoiceText(Context context, Role role, boolean dark) {
        if (role == Role.ACCENT) {
            ThemeAccent accent = Settings.THEME_ACCENT.get();
            if (accent == ThemeAccent.CUSTOM) {
                String hex = ColorPickerPreference.getColorString(accent.getColor(context), false);
                return str("morphe_theme_picker_custom_value", hex);
            }
            return getAccentEntryName(accent);
        }
        ThemeBackground bg = role.enumSetting(dark).get();
        if (!bg.isAvailable(dark)) {
            bg = ThemeBackground.APP_DEFAULT;
        }
        if (bg == ThemeBackground.CUSTOM) {
            StringSetting customSetting = role.customSetting(dark);
            String hex = ColorPickerPreference.getColorString(bg.getColor(context, dark, customSetting), false);
            return str("morphe_theme_picker_custom_value", hex);
        }
        return getBackgroundEntryName(bg, dark);
    }

    private static String getBackgroundEntryName(ThemeBackground background, boolean dark) {
        return switch (background) {
            case APP_DEFAULT -> str("morphe_settings_name_default_item");
            case CUSTOM -> str("morphe_theme_picker_custom");
            case PURE_BLACK, MATERIAL_YOU_NEUTRAL, MATERIAL_YOU_PRIMARY,
                 MATERIAL_YOU_SECONDARY, MATERIAL_YOU_TERTIARY ->
                    str("morphe_theme_entry_" + background.name().toLowerCase(Locale.ROOT));
            default -> str("morphe_theme_entry_" + (dark ? "dark_" : "light_")
                    + background.name().toLowerCase(Locale.ROOT));
        };
    }

    private static String getAccentEntryName(ThemeAccent accent) {
        return switch (accent) {
            case APP_DEFAULT -> str("morphe_settings_name_default_item");
            case CUSTOM -> str("morphe_theme_picker_custom");
            default -> str("morphe_theme_entry_" + accent.name().toLowerCase(Locale.ROOT));
        };
    }

    private static void styleInlineSwitch(Switch toggle, @ColorInt int textColor,
                                          @ColorInt int secondaryColor, @ColorInt int dividerColor) {
        int[][] states = {{android.R.attr.state_checked}, {}};
        toggle.setThumbTintList(new ColorStateList(states, new int[]{
                RedditSettingsStyle.getSettingsBackgroundColor(), secondaryColor
        }));
        toggle.setTrackTintList(new ColorStateList(states, new int[]{
                textColor, dividerColor
        }));
    }

    private static GradientDrawable createBorderedBackground(int radiusDp, @ColorInt int fillColor,
                                                             int strokeDp, @ColorInt int strokeColor) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setCornerRadius(Dim.dp(radiusDp));
        drawable.setColor(fillColor);
        drawable.setStroke(Dim.dp(strokeDp), strokeColor);
        return drawable;
    }

    private static boolean isCloseToSurface(@ColorInt int color, @ColorInt int surface) {
        return ColorUtils.calculateContrast(color | 0xFF000000, surface | 0xFF000000) < 1.15;
    }

    private static LinearLayout.LayoutParams lp(int width, int height) {
        return new LinearLayout.LayoutParams(width, height);
    }

    @ColorInt
    static int getTextColor() {
        return RedditSettingsStyle.isModernStyle()
                ? RedditSettingsStyle.getTextColor()
                : ThemeUtils.getAppForegroundColor();
    }

    @ColorInt
    static int getSecondaryColor() {
        return RedditSettingsStyle.isModernStyle()
                ? RedditSettingsStyle.secondaryColor()
                : ThemeUtils.getDialogSecondaryTextColor();
    }

    @ColorInt
    private static int getSurfaceColor() {
        int bg = RedditSettingsStyle.getSettingsBackgroundColor();
        return ColorUtils.calculateLuminance(bg) < DARK_LUMINANCE
                ? ColorUtils.blendARGB(bg, Color.WHITE, 0.06f)
                : Color.WHITE;
    }

    @ColorInt
    static int getDividerColor(@ColorInt int bg, @ColorInt int text) {
        return ColorUtils.setAlphaComponent(ColorUtils.blendARGB(bg, text, DIVIDER_BLEND), 255);
    }

    private static final class SwatchView extends View {
        enum Mode {
            SOLID,
            DEFAULT_RING,
            RAINBOW_RING
        }

        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        private final float circleDiameter;
        private final float selectStrokeWidth = Dim.dp(2f);
        private final float defaultOuterStrokeWidth = Dim.dp(1f);
        private final float defaultInnerStrokeWidth = Dim.dp(2f);
        private final float rainbowStrokeWidth = Dim.dp(5f);

        private Mode mode = Mode.SOLID;
        @ColorInt
        private int fillColor;
        @ColorInt
        private int outlineColor;
        private boolean showSelectionRing;
        @ColorInt
        private int selectionColor;
        @Nullable
        private SweepGradient rainbowGradient;

        SwatchView(Context context, int sizePx, int circleDiameterPx) {
            super(context);
            this.circleDiameter = circleDiameterPx;
            strokePaint.setStyle(Paint.Style.STROKE);
            setMinimumWidth(sizePx);
            setMinimumHeight(sizePx);
        }

        void setSelectionState(boolean selected, @ColorInt int selectionColor) {
            this.showSelectionRing = selected;
            this.selectionColor = selectionColor;
            invalidate();
        }

        void setColorFill(@ColorInt int fillColor, @ColorInt int outlineColor) {
            this.mode = Mode.SOLID;
            this.fillColor = fillColor;
            this.outlineColor = outlineColor;
            invalidate();
        }

        void setDefaultRing(@ColorInt int outerGreyColor) {
            this.mode = Mode.DEFAULT_RING;
            this.outlineColor = outerGreyColor == Color.TRANSPARENT ? DEFAULT_RING_GREY : outerGreyColor;
            invalidate();
        }

        void setRainbowRing() {
            this.mode = Mode.RAINBOW_RING;
            invalidate();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w > 0 && h > 0) {
                rainbowGradient = new SweepGradient(w / 2f, h / 2f, RAINBOW_COLORS, null);
            }
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            final int w = getWidth();
            final int h = getHeight();
            if (w <= 0 || h <= 0) {
                return;
            }
            final float cx = w / 2f;
            final float cy = h / 2f;
            final float radius = circleDiameter / 2f;

            switch (mode) {
                case SOLID -> {
                    fillPaint.setColor(fillColor);
                    canvas.drawCircle(cx, cy, radius, fillPaint);
                    if (Color.alpha(outlineColor) != 0) {
                        strokePaint.setShader(null);
                        strokePaint.setColor(outlineColor);
                        strokePaint.setStrokeWidth(defaultOuterStrokeWidth);
                        canvas.drawCircle(cx, cy, radius - defaultOuterStrokeWidth / 2f, strokePaint);
                    }
                }
                case DEFAULT_RING -> {
                    strokePaint.setShader(null);
                    strokePaint.setColor(Color.WHITE);
                    strokePaint.setStrokeWidth(defaultInnerStrokeWidth);
                    canvas.drawCircle(cx, cy,
                            radius - defaultOuterStrokeWidth - defaultInnerStrokeWidth / 2f, strokePaint);

                    strokePaint.setColor(DEFAULT_RING_GREY);
                    strokePaint.setStrokeWidth(defaultOuterStrokeWidth);
                    canvas.drawCircle(cx, cy, radius - defaultOuterStrokeWidth / 2f, strokePaint);
                }
                case RAINBOW_RING -> {
                    if (rainbowGradient != null) {
                        strokePaint.setShader(rainbowGradient);
                        strokePaint.setStrokeWidth(rainbowStrokeWidth);
                        canvas.drawCircle(cx, cy, radius - rainbowStrokeWidth / 2f, strokePaint);
                        strokePaint.setShader(null);
                    }
                }
            }

            if (showSelectionRing) {
                final float selRadius = Math.min(cx, cy) - selectStrokeWidth / 2f;
                strokePaint.setShader(null);
                strokePaint.setColor(selectionColor);
                strokePaint.setStrokeWidth(selectStrokeWidth);
                canvas.drawCircle(cx, cy, selRadius, strokePaint);
            }
        }
    }
}
