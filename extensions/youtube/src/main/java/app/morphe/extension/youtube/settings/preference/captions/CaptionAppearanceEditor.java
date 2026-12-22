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

import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toolbar;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.text.NumberFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.IntegerSetting;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.settings.preference.ToolbarButtons;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.LanguageDirection;
import app.morphe.extension.youtube.patches.captions.CaptionDialogs;
import app.morphe.extension.youtube.patches.captions.CaptionProfiles;
import app.morphe.extension.youtube.patches.captions.CaptionAppearancePreview;
import app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle;
import app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle.Field;
import app.morphe.extension.youtube.patches.captions.CaptionCustomFont;
import app.morphe.extension.youtube.patches.captions.CaptionViewportPatch;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.settings.preference.YouTubePreferenceFragment;

/**
 * Caption appearance editor. Preview state is derived from the same profiles as playback.
 * <p>
 * Shown as a full screen dialog over the current activity. An activity of its own would need
 * a manifest entry, and root installs that mount the patched app keep the original manifest.
 */
@SuppressWarnings("deprecation")
public final class CaptionAppearanceEditor {
    private static final String PREFIX = "morphe_caption_appearance_";
    private static final int PREVIEW_VERTICAL_INSETS_DP = 132;
    private static final int STYLE_SWITCH_HEIGHT_DP = 48;
    private static final int EDGE_CARD_HEIGHT_DP = 64;
    private static final int EDGE_SAMPLE_HEIGHT_DP = 28;
    private static final int ADD_FONT = -2;
    private static final String[] TABS = {"layout", "text_group", "background", "edge"};
    private static final String[] COLORS = {"white", "black", "yellow", "cyan", "green", "red", "blue"};
    private final Context context;
    private final Dialog dialog;
    private final FrameLayout container;
    private CaptionAppearancePreview preview;
    private LinearLayout profiles;
    private LinearLayout tabs;
    private LinearLayout controls;
    private LinearLayout languageBar;
    private ScrollView scroll;
    private final boolean full, styling;
    private boolean dual, secondary;
    private int tab;
    private int headerState = -1;
    private int controlWidth;
    private boolean appearanceChanged;
    private enum ResetScope { PROFILE, PRIMARY, SECONDARY }
    private final Map<IntegerSetting, Integer> manualPositions = new LinkedHashMap<>();
    private final Map<OpacityKey, Integer> manualOpacities = new LinkedHashMap<>();

    private record OpacityKey(StringSetting profile, Field field) {}
    private final Map<IntegerSetting, Integer> integers = new LinkedHashMap<>();
    private final Map<StringSetting, String> styles = new LinkedHashMap<>();

    public static boolean isPatchIncluded() {
        return false; // Patched on versions with native wrapping and vertical placement hooks.
    }

    /**
     * Shows the editor over the activity of the context.
     */
    public static boolean show(Context context) {
        // Changing the style from the player must not restart an active video.
        return show(context, () -> Utils.showToastLong(str("morphe_settings_restart_dialog_message")));
    }

    static boolean show(Context context, Runnable restartNeeded) {
        try {
            boolean initial = Settings.USE_ANDROID_CAPTION_STYLE.get();
            return CaptionDialogs.show(new CaptionAppearanceEditor(context).dialog, () -> {
                if (initial != Settings.USE_ANDROID_CAPTION_STYLE.get()) restartNeeded.run();
            });
        } catch (Exception ex) {
            Logger.printException(() -> "show failure", ex);
            return false;
        }
    }

    private CaptionAppearanceEditor(Context host) {
        String theme = Utils.isDarkModeEnabled() ? "Theme.YouTube.Settings.Dark" : "Theme.YouTube.Settings";
        dialog = new Dialog(host, ResourceUtils.getIdentifierOrThrow(ResourceType.STYLE, theme));
        context = dialog.getContext();
        full = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && isPatchIncluded();
        styling = full && CaptionAppearanceStyle.isPatchIncluded();

        container = new FrameLayout(context) {
            @Override
            protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
                super.onSizeChanged(width, height, oldWidth, oldHeight);
                // The host activity handles rotation itself, so the layout is built again here.
                if (oldWidth != 0) post(() -> build(getResources().getConfiguration()));
            }

            @Override
            protected void onDetachedFromWindow() {
                super.onDetachedFromWindow();
                saveChanges();
            }

            @Override
            public void onWindowFocusChanged(boolean hasWindowFocus) {
                super.onWindowFocusChanged(hasWindowFocus);
                // Focus is also lost when the app goes to the background.
                if (!hasWindowFocus) saveChanges();
            }
        };
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(container);
        container.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        Window window = dialog.getWindow();
        if (window != null) {
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            YouTubePreferenceFragment.setNavigationBarColor(window);
        }
        build(context.getResources().getConfiguration());
    }

    private void build(Configuration configuration) {
        LinearLayout root = column(context);
        LanguageDirection.apply(root);
        root.setBackgroundColor(ThemeUtils.getAppBackgroundColor());
        Toolbar toolbar = new Toolbar(context);
        toolbar.setTitle(str(PREFIX + "editor_title"));
        toolbar.setSubtitleTextColor(tone(.69f));
        toolbar.setTitleTextColor(ThemeUtils.getAppForegroundColor());
        toolbar.setNavigationIcon(YouTubePreferenceFragment.getBackButtonDrawable());
        toolbar.setNavigationContentDescription(str(PREFIX + "back"));
        toolbar.setNavigationOnClickListener(view -> dialog.dismiss());
        root.addView(toolbar);
        LinearLayout panel = column(context);
        if (styling) {
            var toggle = CustomDialog.createSwitch(context, str(PREFIX + "use_android_style"),
                    Settings.USE_ANDROID_CAPTION_STYLE.get());
            toggle.setPaddingRelative(Dim.dp16, 0, Dim.dp16, 0);
            toggle.setOnCheckedChangeListener((button, checked) -> {
                Settings.USE_ANDROID_CAPTION_STYLE.save(checked);
                buildPanel(panel, toolbar, configuration);
            });
            root.addView(toggle);
        }
        root.addView(panel, new LinearLayout.LayoutParams(-1, 0, 1));
        container.removeAllViews();
        container.addView(root);
        buildPanel(panel, toolbar, configuration);
    }

    private void buildPanel(LinearLayout root, Toolbar toolbar, Configuration configuration) {
        root.removeAllViews();
        toolbar.getMenu().clear();
        final boolean androidStyle = styling && Settings.USE_ANDROID_CAPTION_STYLE.get();
        final boolean wide = configuration.screenWidthDp >= 480
                && configuration.orientation == Configuration.ORIENTATION_LANDSCAPE;
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        var example = new CaptionAppearancePreview(context, androidStyle);
        example.setBackground(surface(Color.BLACK, 12, Color.TRANSPARENT));
        example.setClipToOutline(true);
        final int previewHeight = configuration.screenHeightDp - PREVIEW_VERTICAL_INSETS_DP
                - (styling ? STYLE_SWITCH_HEIGHT_DP : 0);
        final int width = wide ? Math.min(configuration.screenWidthDp * 4 / 10, previewHeight * 16 / 9)
                : Math.min(configuration.screenWidthDp - 32, Math.min(560, configuration.screenHeightDp * 4 / 7));
        LinearLayout sample = column(context);
        sample.setGravity(Gravity.CENTER_HORIZONTAL);
        sample.setPadding(Dim.dp16, Dim.dp12, Dim.dp16, Dim.dp12);
        final int previewWidth = Dim.dp(Math.max(128, width));
        sample.addView(example, new LinearLayout.LayoutParams(previewWidth, -2));
        body.addView(sample, new LinearLayout.LayoutParams(wide ? previewWidth + Dim.dp32 : -1, -2));

        if (androidStyle) {
            toolbar.setSubtitle(null);
            LinearLayout options = column(context);
            options.setPaddingRelative(Dim.dp16, 0, Dim.dp16, Dim.dp16);
            if (!wide) divider(options);
            options.addView(androidSettings());
            body.addView(options, wide ? new LinearLayout.LayoutParams(0, -2, 1)
                    : new LinearLayout.LayoutParams(-1, -2));
            ScrollView page = new ScrollView(context);
            page.addView(body);
            root.addView(page);
            return;
        }

        toolbar.setSubtitle(str(PREFIX + "auto_save"));
        headerState = -1;
        controlWidth = 0;
        ToolbarButtons.addToolbarButton(toolbar, "morphe_settings_reset", str("morphe_settings_reset"),
                this::chooseReset);
        profiles = segments(context);
        LinearLayout.LayoutParams profileParams = new LinearLayout.LayoutParams(-1, -2);
        profileParams.setMarginStart(Dim.dp16);
        profileParams.setMarginEnd(Dim.dp16);
        if (full) root.addView(profiles, profileParams);
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        preview = example;
        preview.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            String hint = str(PREFIX + (example.companionHiddenForSpace() ? "preview_primary_only" : "auto_save"));
            if (!hint.contentEquals(toolbar.getSubtitle())) toolbar.setSubtitle(hint);
        });

        LinearLayout editor = column(context);
        body.addView(editor, wide ? new LinearLayout.LayoutParams(0, -1, 1)
                : new LinearLayout.LayoutParams(-1, 0, 1));
        tabs = segments(context);
        LinearLayout.LayoutParams tabParams = new LinearLayout.LayoutParams(-1, -2);
        tabParams.setMarginStart(Dim.dp16);
        tabParams.setMarginEnd(Dim.dp16);
        if (styling) {
            var strip = new HorizontalScrollView(context);
            strip.setFillViewport(true);
            strip.setScrollbarFadingEnabled(false);
            strip.addView(tabs);
            editor.addView(strip, tabParams);
        }
        languageBar = column(context);
        languageBar.setPaddingRelative(Dim.dp16, 0, Dim.dp16, 0);
        editor.addView(languageBar);
        scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        controls = column(context);
        controls.setPaddingRelative(Dim.dp16, Dim.dp8, Dim.dp16, Dim.dp24);
        scroll.addView(controls);
        controls.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int available = right - left - view.getPaddingLeft() - view.getPaddingRight();
            if (available > 0 && available != controlWidth) {
                controlWidth = available;
                view.post(() -> render(false));
            }
        });
        editor.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        render(true);
    }

    private TextView androidSettings() {
        var summary = new SpannableString(str(PREFIX + "android_summary"));
        summary.setSpan(new RelativeSizeSpan(.82f), 0, summary.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        summary.setSpan(new ForegroundColorSpan(tone(.69f)), 0, summary.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        var label = TextUtils.concat(str(PREFIX + "android_settings"), "\n", summary);
        TextView link = action(context, label, false, () -> {
            try {
                // MainActivity routes caption settings intents back to this editor.
                context.getApplicationContext().startActivity(new Intent(android.provider.Settings.ACTION_CAPTIONING_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (ActivityNotFoundException | SecurityException ex) {
                Logger.printInfo(() -> "Could not open Android caption settings", ex);
                Utils.showToastLong(str(PREFIX + "android_unavailable"));
            }
        });
        link.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        link.setPaddingRelative(0, Dim.dp12, 0, Dim.dp12);
        link.setCompoundDrawablePadding(Dim.dp12);
        link.setCompoundDrawablesRelativeWithIntrinsicBounds(
                ResourceUtils.getIdentifier(context, ResourceType.DRAWABLE, "yt_outline_closed_caption_black_24"), 0,
                ResourceUtils.getIdentifier(context, ResourceType.DRAWABLE, "quantum_ic_open_in_new_white_18"), 0);
        link.setCompoundDrawableTintList(ColorStateList.valueOf(ThemeUtils.getAppForegroundColor()));
        return link;
    }

    private boolean independent() { return dual && styling && Settings.BILINGUAL_CAPTION_INDEPENDENT.get(); }

    private IntegerSetting size() { return dual ? Settings.BILINGUAL_CAPTION_SCALE : Settings.CAPTION_SCALE; }
    private IntegerSetting width() { return dual ? Settings.BILINGUAL_CAPTION_WIDTH : Settings.CAPTION_WIDTH; }
    private IntegerSetting widthMode() {
        return dual ? Settings.BILINGUAL_CAPTION_WIDTH_MODE : Settings.CAPTION_WIDTH_MODE;
    }

    private boolean automaticWidth() { return Settings.automaticCaptionWidth(dual, number(widthMode())); }

    private IntegerSetting position() { return dual ? Settings.BILINGUAL_CAPTION_POSITION : Settings.CAPTION_POSITION; }
    private StringSetting style() { return dual ? Settings.BILINGUAL_CAPTION_STYLE : Settings.CAPTION_STYLE; }

    private int number(IntegerSetting setting) {
        Integer edited = integers.get(setting);
        return edited != null ? edited : setting.get();
    }

    private String encoded(StringSetting setting) {
        return styles.getOrDefault(setting, setting.get());
    }

    private CaptionAppearanceStyle primaryStyle() { return CaptionAppearanceStyle.decode(encoded(style())); }

    private CaptionAppearanceStyle editStyle() {
        String value = independent() && secondary ? encoded(Settings.BILINGUAL_SECONDARY_CAPTION_STYLE) : "";
        return value.isEmpty() ? primaryStyle() : CaptionAppearanceStyle.decode(value);
    }

    private void saveStyle(CaptionAppearanceStyle value) {
        String valueToSave = value.encode();
        if (independent() && secondary) {
            styles.put(Settings.BILINGUAL_SECONDARY_CAPTION_STYLE, valueToSave.isEmpty()
                    ? CaptionAppearanceStyle.EXPLICIT_DEFAULT : valueToSave);
        } else {
            if (valueToSave.equals(encoded(style()))) return;
            styles.put(style(), valueToSave);
        }
        updatePreview();
    }

    private void save(IntegerSetting setting, int value) {
        if (number(setting) == value) return;
        integers.put(setting, value);
        updatePreview();
    }

    private void saveChanges() {
        boolean changed = appearanceChanged;
        appearanceChanged = false;
        for (var item : integers.entrySet()) {
            IntegerSetting setting = item.getKey();
            int value = item.getValue();
            if (setting.get() == value) continue;
            setting.save(value);
            changed = true;
        }
        for (var item : styles.entrySet()) {
            StringSetting setting = item.getKey();
            String value = item.getValue();
            if (setting.get().equals(value)) continue;
            setting.save(value);
            changed = true;
        }
        integers.clear();
        styles.clear();
        if (changed) CaptionViewportPatch.onAppearanceChanged();
    }

    private void chooseReset() {
        if (!independent()) {
            confirmReset(ResetScope.PROFILE);
            return;
        }
        String[] labels = {str(PREFIX + "reset_primary"), str(PREFIX + "reset_secondary"),
                str(PREFIX + "reset_bilingual")};
        ResetScope[] scopes = {ResetScope.PRIMARY, ResetScope.SECONDARY, ResetScope.PROFILE};
        CaptionDialogs.show(CustomDialogListPreference.createActionListDialog(context, str("morphe_settings_reset"),
                labels, index -> confirmReset(scopes[index])));
    }

    private void confirmReset(ResetScope scope) {
        String label = str(PREFIX + switch (scope) {
            case PRIMARY -> "reset_primary";
            case SECONDARY -> "reset_secondary";
            case PROFILE -> dual ? "reset_bilingual" : "reset_single";
        });
        String detail = str(PREFIX + switch (scope) {
            case PRIMARY -> "reset_primary_detail";
            case SECONDARY -> "reset_secondary_detail";
            case PROFILE -> "reset_profile_detail";
        });
        CaptionDialogs.show(new CustomDialog.Builder(context)
                .setTitle(label)
                .setMessage(detail)
                .setOkButton(str("morphe_settings_reset"), () -> reset(scope))
                .setCancelButton()
                .build().getDialog());
    }

    private void reset(ResetScope scope) {
        if (scope == ResetScope.SECONDARY) CaptionFontPicker.fontChosen(Settings.BILINGUAL_SECONDARY_CAPTION_STYLE);
        else if (styling) CaptionFontPicker.fontChosen(style());
        if (scope == ResetScope.PRIMARY) {
            var reset = resetPrimaryStyle(primaryStyle(), encoded(Settings.BILINGUAL_SECONDARY_CAPTION_STYLE),
                    number(size()), number(Settings.BILINGUAL_SECONDARY_CAPTION_SCALE), size().defaultValue);
            styles.put(Settings.BILINGUAL_SECONDARY_CAPTION_STYLE, reset.secondaryStyle());
            save(Settings.BILINGUAL_SECONDARY_CAPTION_SCALE, reset.secondarySize());
            save(size(), size().defaultValue);
            styles.put(style(), reset.primaryStyle());
            manualOpacities.remove(new OpacityKey(style(), Field.TEXT_OPACITY));
            manualOpacities.remove(new OpacityKey(style(), Field.LINE_OPACITY));
        } else if (scope == ResetScope.SECONDARY) {
            styles.put(Settings.BILINGUAL_SECONDARY_CAPTION_STYLE, CaptionAppearanceStyle.EXPLICIT_DEFAULT);
            save(Settings.BILINGUAL_SECONDARY_CAPTION_SCALE, size().defaultValue);
            clearManualOpacity(Settings.BILINGUAL_SECONDARY_CAPTION_STYLE);
        } else {
            save(size(), size().defaultValue);
            if (full) {
                save(width(), width().defaultValue);
                save(widthMode(), 1);
                save(position(), position().defaultValue);
                manualPositions.remove(position());
            }
            if (styling) {
                styles.put(style(), "");
                clearManualOpacity(style());
            }
            if (dual && styling) {
                Settings.BILINGUAL_CAPTION_INDEPENDENT.save(false);
                Settings.BILINGUAL_PRIMARY_BELOW.save(false);
                appearanceChanged = true;
                save(Settings.BILINGUAL_CAPTION_GAP, -1);
                matchPrimary();
                clearManualOpacity(Settings.BILINGUAL_SECONDARY_CAPTION_STYLE);
            }
            secondary = false;
        }
        // A confirmed reset must persist with the switches, even if the editor stays open.
        saveChanges();
        render(false);
    }

    record PrimaryReset(String primaryStyle, String secondaryStyle, int secondarySize) {}

    static PrimaryReset resetPrimaryStyle(CaptionAppearanceStyle primary, String secondary,
            int primarySize, int secondarySize, int defaultSize) {
        // Materialize inherited secondary values only if the primary reset would change them.
        if (secondary.isEmpty()) {
            secondary = primary.with(Field.WINDOW_COLOR, -1).with(Field.WINDOW_OPACITY, -1).encode();
        }
        if (secondarySize == -1 && primarySize != defaultSize) secondarySize = primarySize;
        String primaryDefault = CaptionAppearanceStyle.DEFAULT
                .with(Field.WINDOW_COLOR, primary.get(Field.WINDOW_COLOR))
                .with(Field.WINDOW_OPACITY, primary.get(Field.WINDOW_OPACITY)).encode();
        return new PrimaryReset(primaryDefault, secondary, secondarySize);
    }

    private void clearManualOpacity(StringSetting profile) {
        manualOpacities.keySet().removeIf(key -> key.profile() == profile);
    }

    private void matchPrimary() {
        CaptionFontPicker.fontChosen(Settings.BILINGUAL_SECONDARY_CAPTION_STYLE);
        styles.put(Settings.BILINGUAL_SECONDARY_CAPTION_STYLE, "");
        save(Settings.BILINGUAL_SECONDARY_CAPTION_SCALE, -1);
    }

    private void render(boolean top) {
        View root = scroll.getRootView();
        var focus = rememberFocus(root);
        int oldY = top ? 0 : scroll.getScrollY();
        preview.showWidthOutline(full && tab == 0);
        int nextHeader = (tab << 3) | (dual ? 4 : 0) | (independent() ? 2 : 0) | (secondary ? 1 : 0);
        if (nextHeader != headerState) {
            headerState = nextHeader;
            profiles.removeAllViews();
            if (full) {
                segment(profiles, str(PREFIX + "profile_single"), !dual, () -> selectProfile(false));
                segment(profiles, str(PREFIX + "profile_bilingual"), dual, () -> selectProfile(true));
            }
            tabs.removeAllViews();
            for (int i = 0; styling && i < TABS.length; i++) {
                int index = i;
                segment(tabs, str(PREFIX + TABS[i]), tab == i, () -> {
                    if (tab == index) return;
                    tab = index;
                    render(true);
                });
            }
            languageBar.removeAllViews();
            if (independent()) {
                LinearLayout row = segments(context);
                segment(row, str(PREFIX + "primary"), !secondary, () -> selectLanguage(false));
                segment(row, str(PREFIX + "secondary"), secondary, () -> selectLanguage(true));
                languageBar.addView(row);
            }
        }
        controls.removeAllViews();
        if (dual && styling && tab == 0) {
            toggle("independent", independent(), enabled -> {
                Settings.BILINGUAL_CAPTION_INDEPENDENT.save(enabled);
                appearanceChanged = true;
                render(true);
            });
        }
        if (independent() && secondary && tab != 0 && encoded(Settings.BILINGUAL_SECONDARY_CAPTION_STYLE).isEmpty()) {
            controls.addView(secondaryLabel(context, str(PREFIX + "matches_primary_style")));
        }
        if (independent() && secondary && tab == 0) {
            controls.addView(action(context, str(PREFIX + "match_primary"), false, () -> {
                matchPrimary();
                render(false);
            }));
        }
        switch (tab) {
            case 1 -> {
                options(Field.FONT, "font");
                options(Field.TEXT_COLOR, "text_color");
                opacity(Field.TEXT_OPACITY, "text_opacity");
            }
            case 2 -> {
                heading(str(PREFIX + "line_group"));
                options(Field.LINE_COLOR, "line_color", false);
                opacity(Field.LINE_OPACITY, "opacity");
                divider(controls);
                heading(dual ? str(PREFIX + "shared_window") : str(PREFIX + "window_group"));
                options(Field.WINDOW_COLOR, "window_color", false);
                opacity(Field.WINDOW_OPACITY, "opacity");
            }
            case 3 -> {
                options(Field.SHADOW, "shadow");
                if (editStyle().get(Field.SHADOW) >= 0
                        && editStyle().get(Field.SHADOW) != CaptionAppearanceStyle.NONE) {
                    options(Field.SHADOW_COLOR, "shadow_color");
                }
            }
            default -> layoutControls();
        }
        updatePreview();
        restoreScrollAndFocus(scroll, root, oldY, focus);
    }

    private void selectProfile(boolean bilingual) {
        if (dual == bilingual) return;
        dual = bilingual;
        secondary = false;
        render(true);
    }

    private void selectLanguage(boolean second) {
        if (secondary == second) return;
        secondary = second;
        render(false);
    }

    private void layoutControls() {
        IntegerSetting scaling = independent() && secondary ? Settings.BILINGUAL_SECONDARY_CAPTION_SCALE : size();
        boolean matchesSize = number(scaling) == -1;
        int scale = matchesSize ? number(size()) : number(scaling);
        slider(str("morphe_caption_size_slider_title"), scale, 30, 150, 5,
                this::percent, value -> save(scaling, value), true,
                matchesSize ? str(PREFIX + "matches_primary", percent(scale)) : null);
        if (!full) return;
        if (independent()) {
            divider(controls);
            heading(str(PREFIX + "shared_layout"));
        }
        boolean automaticWidth = automaticWidth();
        toggle("automatic_width", automaticWidth, checked -> {
            save(widthMode(), checked ? 1 : 0);
            render(false);
        });
        slider(str("morphe_caption_width_title"), number(width()), 50, 100, 1,
                this::percent, value -> save(width(), value), !automaticWidth,
                automaticWidth ? str(PREFIX + "automatic_width") : null);
        boolean automatic = number(position()) < 0;
        toggle("automatic_position", automatic, checked -> {
            IntegerSetting setting = position();
            if (checked) manualPositions.put(setting, number(setting));
            Integer manual = manualPositions.get(setting);
            save(setting, checked ? -1 : manual != null ? manual : 100);
            render(false);
        });
        slider(str("morphe_caption_position_slider_title"), Math.max(0, number(position())), 0, 100, 1,
                this::percent, value -> save(position(), value), !automatic,
                automatic ? str(PREFIX + "automatic_position") : null);
        LinearLayout ends = new LinearLayout(context);
        ends.addView(secondaryLabel(context, str(PREFIX + "bottom")), new LinearLayout.LayoutParams(0, -2, 1));
        ends.addView(secondaryLabel(context, str(PREFIX + "top")));
        controls.addView(ends);
        if (independent()) {
            IntegerSetting gap = Settings.BILINGUAL_CAPTION_GAP;
            slider(str(PREFIX + "gap"), number(gap), -1, 32, 1,
                    value -> value < 0 ? str(PREFIX + "default") : NumberFormat.getIntegerInstance().format(value),
                    value -> save(gap, value), true, null);
            LinearLayout order = segments(context);
            boolean below = Settings.BILINGUAL_PRIMARY_BELOW.get();
            segment(order, str(PREFIX + "primary_above"), !below, () -> setOrder(false));
            segment(order, str(PREFIX + "primary_below"), below, () -> setOrder(true));
            controls.addView(order);
        }
        if (styling) {
            divider(controls);
            toggle("override_publisher_styles", Settings.OVERRIDE_PUBLISHER_CAPTION_STYLES.get(), checked -> {
                Settings.OVERRIDE_PUBLISHER_CAPTION_STYLES.save(checked);
                appearanceChanged = true;
            });
            controls.addView(secondaryLabel(context, str(PREFIX + "override_publisher_styles_summary")));
        }
    }

    private void setOrder(boolean below) {
        Settings.BILINGUAL_PRIMARY_BELOW.save(below);
        appearanceChanged = true;
        render(false);
    }

    private void updatePreview() {
        CaptionAppearanceStyle first = styling ? primaryStyle() : CaptionAppearanceStyle.DEFAULT;
        CaptionAppearanceStyle second = first;
        if (independent()) {
            String stored = encoded(Settings.BILINGUAL_SECONDARY_CAPTION_STYLE);
            second = CaptionProfiles.secondaryStyle(first,
                    stored.isEmpty() ? first : CaptionAppearanceStyle.decode(stored),
                    number(size()), number(Settings.BILINGUAL_SECONDARY_CAPTION_SCALE));
        }
        preview.update(number(size()), full ? number(width()) : 100, full ? number(position()) : -1,
                full && automaticWidth(), dual, first, second, independent() && Settings.BILINGUAL_PRIMARY_BELOW.get(),
                independent() ? number(Settings.BILINGUAL_CAPTION_GAP) : -1);
    }

    private void heading(String title) {
        TextView label = secondaryLabel(context, title);
        medium(label);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) label.setAccessibilityHeading(true);
        label.setPadding(0, Dim.dp12, 0, Dim.dp4);
        controls.addView(label);
    }

    private android.widget.Switch toggle(String key, boolean checked, java.util.function.Consumer<Boolean> change) {
        var toggle = CustomDialog.createSwitch(context, str(PREFIX + key), checked);
        toggle.setTag("toggle:" + key + ":" + controls.getChildCount());
        toggle.setOnCheckedChangeListener((button, value) -> change.accept(value));
        controls.addView(toggle);
        return toggle;
    }

    private String percent(int value) {
        return NumberFormat.getPercentInstance().format(value / 100d);
    }

    private void opacity(Field field, String key) {
        boolean shared = field == Field.WINDOW_OPACITY;
        CaptionAppearanceStyle value = shared ? primaryStyle() : editStyle();
        int opacity = value.get(field);
        StringSetting profile = !shared && independent() && secondary
                ? Settings.BILINGUAL_SECONDARY_CAPTION_STYLE : style();
        var memory = new OpacityKey(profile, field);
        var defaultToggle = toggle("default_opacity", opacity < 0, useDefault -> {
            if (useDefault) manualOpacities.put(memory, (shared ? primaryStyle() : editStyle()).get(field));
            Integer manual = manualOpacities.get(memory);
            apply(field, useDefault ? -1 : manual != null ? manual : 10, shared);
            render(false);
        });
        defaultToggle.setTag("default:" + field.name());
        slider(str(PREFIX + key), opacity < 0 ? 10 : opacity, 0, 10, 1,
                step -> percent(step * 10), step -> apply(field, step, shared), opacity >= 0,
                opacity < 0 ? str(PREFIX + "default") : null).setTag("slider:" + field.name());
    }

    private void apply(Field field, int option, boolean shared) {
        if (shared) {
            String encoded = primaryStyle().with(field, option).encode();
            if (!encoded(style()).equals(encoded)) styles.put(style(), encoded);
            updatePreview();
        } else saveStyle(editStyle().with(field, option));
    }

    private void options(Field field, String key) {
        options(field, key, true);
    }

    private void options(Field field, String key, boolean showHeading) {
        String title = str(PREFIX + key);
        if (showHeading) heading(title);
        boolean shared = field == Field.WINDOW_COLOR;
        int selected = (shared ? primaryStyle() : editStyle()).get(field);
        if (field == Field.FONT && CaptionCustomFont.isImported(selected)
                && CaptionCustomFont.current(selected) == null) {
            controls.addView(secondaryLabel(context, str(PREFIX + "custom_font_unavailable")));
            selected = -1;
        }
        boolean color = field != Field.FONT && field != Field.SHADOW;
        int[] values = field == Field.FONT ? fontOptions() : field == Field.SHADOW ? new int[]{-1, CaptionAppearanceStyle.NONE,
                CaptionAppearanceStyle.OUTLINE, 0, 1} : java.util.stream.IntStream
                .rangeClosed(-1, field.max).toArray();
        int available = controlWidth;
        if (available <= 0) return; // The initial layout passes the actual editor width.
        int spacing = Dim.dp8;
        int minimum = Dim.dp(color ? 58 : 112);
        // Allow multi-word labels to wrap at spaces. A long imported name can be ellipsized.
        TextView label = secondaryLabel(context, "");
        medium(label);
        for (int option : values) {
            if (color && option != -1 || field == Field.FONT && CaptionCustomFont.isImported(option)) continue;
            for (String word : optionLabel(field, option).split(" ")) {
                final int width = (int) Math.ceil(label.getPaint().measureText(word));
                minimum = Math.max(minimum, width + Dim.dp8);
            }
        }
        final int maximum = Math.max(minimum, Dim.dp(color ? 88 : 156));
        int columns = Math.max(1, Math.min(color ? 4 : 3, (available + spacing) / (minimum + spacing)));
        int cardWidth = Math.min(maximum, (available - (columns - 1) * spacing) / columns);
        for (int start = 0; start < values.length; start += columns) {
            LinearLayout row = new LinearLayout(context);
            row.setGravity(Gravity.START | Gravity.TOP);
            controls.addView(row);
            for (int i = start; i < Math.min(start + columns, values.length); i++) {
                View choice = optionTile(field, title, values[i], selected, shared, color);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                        cardWidth, color ? Dim.dp48 : LinearLayout.LayoutParams.MATCH_PARENT);
                params.setMarginEnd(i == start + columns - 1 ? 0 : spacing);
                params.topMargin = spacing;
                row.addView(choice, params);
            }
        }
    }

    private int[] fontOptions() {
        var options = java.util.stream.IntStream.builder();
        for (int i = -1; i <= Field.FONT.max; i++) options.add(i);
        CaptionCustomFont.options().forEach(options::add);
        if (CaptionCustomFont.isSupported()) options.add(ADD_FONT);
        return options.build().toArray();
    }

    private View optionTile(Field field, String title, int option, int selected, boolean shared, boolean color) {
        String name = optionLabel(field, option);
        boolean active = selected == option;
        boolean addFont = field == Field.FONT && option == ADD_FONT;
        Runnable select = addFont ? this::pickFont : () -> choose(field, option, shared);
        if (color) {
            android.widget.FrameLayout target = new android.widget.FrameLayout(context);
            target.setMinimumHeight(Dim.dp48);
            target.setFocusable(true);
            target.setOnClickListener(view -> select.run());
            target.setContentDescription(title + ", " + name);
            target.setTag(field.name() + ":" + option);
            tile(target, active);
            if (option == -1) {
                TextView automatic = label(context, name);
                automatic.setTextSize(13);
                automatic.setGravity(Gravity.CENTER);
                automatic.setPaddingRelative(Dim.dp4, 0, Dim.dp4, 0);
                automatic.setMaxLines(2);
                if (active) medium(automatic);
                target.addView(automatic, new FrameLayout.LayoutParams(-1, -1));
                return target;
            }
            int rgb = CaptionAppearanceStyle.colorSample(option);
            View swatch = new View(context);
            var circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(rgb);
            circle.setStroke(Dim.dp1, tone(.35f));
            swatch.setBackground(circle);
            target.addView(swatch, new android.widget.FrameLayout.LayoutParams(Dim.dp(30), Dim.dp(30), Gravity.CENTER));
            if (active) {
                android.widget.ImageView check = new android.widget.ImageView(context);
                check.setImageResource(Utils.appIsUsingBoldIcons()
                        ? CustomDialogListPreference.DRAWABLE_CHECKMARK_BOLD
                        : CustomDialogListPreference.DRAWABLE_CHECKMARK);
                check.setColorFilter(Color.luminance(rgb) > .18 ? Color.BLACK : Color.WHITE);
                target.addView(check, new android.widget.FrameLayout.LayoutParams(Dim.dp20, Dim.dp20, Gravity.CENTER));
            }
            return target;
        }
        boolean edge = field == Field.SHADOW;
        LinearLayout target = column(context);
        target.setGravity(Gravity.CENTER);
        target.setMinimumHeight(Dim.dp(edge ? EDGE_CARD_HEIGHT_DP : 72));
        int verticalPadding = Dim.dp(edge ? 3 : 8);
        target.setPadding(Dim.dp4, verticalPadding, Dim.dp4, verticalPadding);
        target.setFocusable(true);
        target.setOnClickListener(view -> select.run());
        target.setContentDescription(title + ", " + name);
        target.setTag(field.name() + ":" + option);
        if (field == Field.FONT && CaptionCustomFont.isImported(option)) {
            target.setOnLongClickListener(view -> {
                confirmRemoveFont(option, name);
                return true;
            });
            target.setTooltipText(str(PREFIX + "custom_font_remove_hint"));
        }
        tile(target, active);
        final boolean imported = field == Field.FONT && CaptionCustomFont.isImported(option);
        TextView sample = edge ? new EdgeSample(context, option)
                : imported ? new FontSample(context, option) : label(context, addFont ? "+" : "Aa");
        if (edge) {
            target.addView(sample, new LinearLayout.LayoutParams(-2, Dim.dp(EDGE_SAMPLE_HEIGHT_DP)));
        } else {
            if (!addFont && !imported) sample.setTypeface(CaptionAppearanceStyle.fontSample(option));
            sample.setTextSize(22);
            sample.setGravity(Gravity.CENTER);
            target.addView(sample);
        }
        TextView caption = secondaryLabel(context, name);
        caption.setGravity(Gravity.CENTER);
        if (field == Field.FONT && CaptionCustomFont.isImported(option)) {
            caption.setMaxLines(2);
            caption.setEllipsize(android.text.TextUtils.TruncateAt.END);
        }
        if (edge) {
            String detail = option == -1 ? str(PREFIX + "edge_default_detail") : name;
            target.setContentDescription(title + ", " + detail);
            target.setTooltipText(detail);
        }
        if (active) medium(caption);
        if (edge) target.addView(caption, new LinearLayout.LayoutParams(-1, -2));
        else target.addView(caption);
        return target;
    }

    private void confirmRemoveFont(int id, String name) {
        CaptionDialogs.show(new CustomDialog.Builder(context)
                .setTitle(str(PREFIX + "custom_font_remove_title", name))
                .setMessage(str(PREFIX + "custom_font_remove_message"))
                .setOkButton(str("morphe_settings_remove"), () -> removeFont(id))
                .setCancelButton()
                .build().getDialog());
    }

    private void removeFont(int id) {
        if (!CaptionCustomFont.remove(id)) {
            Utils.showToastLong(str(PREFIX + "custom_font_remove_failed"));
            return;
        }
        for (StringSetting profile : new StringSetting[]{Settings.CAPTION_STYLE, Settings.BILINGUAL_CAPTION_STYLE,
                Settings.BILINGUAL_SECONDARY_CAPTION_STYLE}) {
            String value = encoded(profile);
            String reset = withoutFont(value, id, profile == Settings.BILINGUAL_SECONDARY_CAPTION_STYLE);
            if (!reset.equals(value)) styles.put(profile, reset);
        }
        appearanceChanged = true;
        saveChanges();
        render(false);
    }

    static String withoutFont(String value, int id, boolean secondary) {
        CaptionAppearanceStyle current = CaptionAppearanceStyle.decode(value);
        if (current.get(Field.FONT) != id) return value;
        String reset = current.with(Field.FONT, -1).encode();
        return secondary && reset.isEmpty() ? CaptionAppearanceStyle.EXPLICIT_DEFAULT : reset;
    }

    private void pickFont() {
        StringSetting profile = independent() && secondary ? Settings.BILINGUAL_SECONDARY_CAPTION_STYLE : style();
        saveChanges();
        WeakReference<CaptionAppearanceEditor> editor = new WeakReference<>(this);
        CaptionFontPicker.open(context, profile, id -> {
            CaptionAppearanceEditor current = editor.get();
            if (current == null || !current.dialog.isShowing()) {
                CaptionFontPicker.applyImportedFont(profile, id);
                return;
            }
            // Keep the initiating profile even if the user switches tabs while import completes.
            current.styles.put(profile, CaptionFontPicker.withCustomFont(current.encoded(profile),
                    current.encoded(Settings.BILINGUAL_CAPTION_STYLE),
                    profile == Settings.BILINGUAL_SECONDARY_CAPTION_STYLE, id));
            current.appearanceChanged = true;
            current.saveChanges();
            current.render(false);
        });
    }

    private void choose(Field field, int option, boolean shared) {
        if (field == Field.FONT && CaptionCustomFont.isImported(option) && CaptionCustomFont.current(option) == null) {
            Utils.showToastLong(str(PREFIX + "custom_font_invalid"));
            return;
        }
        if (field == Field.FONT) CaptionFontPicker.fontChosen(
                independent() && secondary ? Settings.BILINGUAL_SECONDARY_CAPTION_STYLE : style());
        apply(field, option, shared);
        render(false);
    }

    /** ScrollView builds all tiles. Open imported files only for samples Android actually draws. */
    private static final class FontSample extends TextView {
        private final int font;
        private boolean requested;

        @SuppressLint("SetTextI18n")
        FontSample(Context context, int font) {
            super(context);
            this.font = font;
            setTextColor(ThemeUtils.getAppForegroundColor());
            setText("Aa");
        }

        @Override protected void onDraw(android.graphics.Canvas canvas) {
            super.onDraw(canvas);
            if (requested) return;
            requested = true;
            Utils.runOnBackgroundThread(() -> {
                var face = CaptionCustomFont.current(font);
                if (face != null) Utils.runOnMainThread(() -> setTypeface(face));
            });
        }
    }

    private static final class EdgeSample extends TextView {
        private final int effect;
        @SuppressLint("SetTextI18n")
        EdgeSample(Context context, int effect) {
            super(context);
            this.effect = effect;
            setText("Aa");
            setTextColor(Color.WHITE);
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 18);
            setGravity(Gravity.CENTER);
            setMinWidth(Dim.dp48);
            setBackground(surface(0xFF526879, 6, Color.TRANSPARENT));
        }

        @Override
        protected void onDraw(android.graphics.Canvas canvas) {
            final int edgeColor = 0xFF212121;
            if (effect == CaptionAppearanceStyle.OUTLINE) {
                var paint = getPaint();
                paint.setStyle(android.graphics.Paint.Style.STROKE);
                paint.setStrokeJoin(android.graphics.Paint.Join.ROUND);
                paint.setStrokeWidth(Dim.dp2);
                int color = paint.getColor();
                paint.setColor(edgeColor);
                canvas.drawText("Aa", (getWidth() - paint.measureText("Aa")) / 2f, getBaseline(), paint);
                paint.setColor(color);
                paint.setStyle(android.graphics.Paint.Style.FILL);
            } else if (effect == 0 || effect == 1) {
                getPaint().setShadowLayer(effect == 0 ? .25f : Dim.dp2,
                        Dim.dp2, Dim.dp2, edgeColor);
            }
            super.onDraw(canvas);
        }
    }

    private String optionLabel(Field field, int option) {
        if (field == Field.FONT && option == ADD_FONT) return str(PREFIX + "add_font");
        if (option == -1) return str(PREFIX + (field == Field.FONT || field == Field.SHADOW ? "default" : "color_auto"));
        if (field == Field.FONT && CaptionCustomFont.isImported(option)) return CaptionCustomFont.displayName(option);
        if (field == Field.FONT) return str(PREFIX + switch (option) {
            case 0 -> "sans_serif";
            case 1 -> "serif";
            case 2 -> "monospace";
            default -> "condensed";
        });
        if (field == Field.SHADOW) return str(PREFIX + switch (option) {
            case 0 -> "hard_shadow";
            case 1 -> "soft_shadow";
            case CaptionAppearanceStyle.OUTLINE -> "outline";
            default -> "none";
        });
        return str(PREFIX + COLORS[option]);
    }

    private SeekBar slider(String title, int value, int min, int max, int step,
                        IntFunction<String> format, IntConsumer change, boolean enabled, @Nullable String initialLabel) {
        LinearLayout header = new LinearLayout(context);
        header.setPadding(0, Dim.dp12, 0, 0);
        TextView heading = label(context, title);
        medium(heading);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        TextView amount = secondaryLabel(context,
                initialLabel == null ? format.apply(Math.max(min, Math.min(max, value))) : initialLabel);
        amount.setGravity(Gravity.END);
        amount.setPaddingRelative(Dim.dp8, 0, 0, 0);
        header.addView(amount);
        controls.addView(header);
        SeekBar slider = new SeekBar(context);
        slider.setContentDescription(title);
        slider.setTag("slider:" + title + ":" + controls.getChildCount());
        slider.setEnabled(enabled);
        // Before Android 10 the slider keeps its own height.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) slider.setMinHeight(Dim.dp48);
        slider.setMax((max - min) / step);
        slider.setProgress((value - min) / step);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (!fromUser) return;
                int next = min + progress * step;
                amount.setText(format.apply(next));
                change.accept(next);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        controls.addView(slider);
        return slider;
    }
}
