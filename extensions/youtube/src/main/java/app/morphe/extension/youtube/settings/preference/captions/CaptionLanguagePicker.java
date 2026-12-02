/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5733
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference.captions;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.youtube.settings.preference.captions.CaptionEditorViews.*;

import android.app.Dialog;
import android.content.ClipData;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toolbar;
import android.window.OnBackInvokedDispatcher;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.youtube.patches.captions.CaptionLanguage;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.settings.preference.YouTubePreferenceFragment;

/** One searchable editor for ordered, multiple and single language choices. */
@SuppressWarnings("deprecation")
final class CaptionLanguagePicker {
    enum Mode { ORDER, KNOWN, SECONDARY, FAVORITES }

    private final Context context;
    private final Mode mode;
    private final List<String> saved;
    private final List<String> selected;
    private final List<CaptionLanguagePreference.Choice> choices;
    private final LinearLayout rows;
    private final LinearLayout results;
    private ScrollView scroll;
    private final EditText search;
    private static final int MOVE_UP = View.generateViewId();
    private static final int MOVE_DOWN = View.generateViewId();
    private LinearLayout menuOptions;

    private CaptionLanguagePicker(Context context, Mode mode, List<String> values) {
        this.context = context;
        this.mode = mode;
        saved = List.copyOf(values);
        selected = new ArrayList<>(values);
        boolean languagesOnly = mode == Mode.KNOWN || mode == Mode.FAVORITES;
        choices = CaptionLanguagePreference.choices(context, values, languagesOnly, mode == Mode.ORDER);
        if (mode == Mode.SECONDARY) choices.add(0, new CaptionLanguagePreference.Choice("off",
                str("morphe_preferred_caption_language_entry_off")));
        rows = column(context);
        results = column(context);
        search = CustomDialog.createEditText(context);
        search.setSingleLine();
        search.setHint(str("morphe_caption_language_search"));
        search.setMinHeight(dp(context, 48));
        search.setPaddingRelative(dp(context, 12), dp(context, 8), dp(context, 12), dp(context, 8));
        search.setBackground(surface(context, tone(.06f), 8, tone(.16f)));
    }

    static void show(Context context, CharSequence title, Mode mode,
                     List<String> values, Consumer<List<String>> save, Runnable changed) {
        new CaptionLanguagePicker(context, mode, values).open(title, save, changed);
    }

    private void open(CharSequence title, Consumer<List<String>> save, Runnable changed) {
        boolean menu = mode == Mode.FAVORITES;
        Switch recent = menu ? menuSwitch("morphe_caption_translation_menu_recent",
                Settings.CAPTION_SHOW_RECENT_LANGUAGES.get()) : null;
        Switch additional = menu ? menuSwitch("morphe_caption_translation_menu_additional",
                Settings.AUTO_TRANSLATE_ADDITIONAL_LANGUAGES.get()) : null;
        boolean savedRecent = menu && recent.isChecked();
        boolean savedAdditional = menu && additional.isChecked();
        BooleanSupplier dirty = () -> !saved.equals(selected) || (menu
                && (recent.isChecked() != savedRecent || additional.isChecked() != savedAdditional));
        Dialog dialog = new Dialog(context);
        Runnable back = () -> {
            if (!dirty.getAsBoolean()) {
                dialog.dismiss();
                return;
            }
            CustomDialog.create(context, str("morphe_caption_language_unsaved_title"),
                    str("morphe_caption_language_unsaved_message"), null,
                    str("morphe_caption_language_discard"), dialog::dismiss,
                    () -> {}, null, null, false).first.show();
        };
        // Back asks to discard the unsaved changes instead of closing the picker.
        dialog.setCancelable(false);
        // The back key, if the app does not use the back callbacks of Android 13 and later.
        dialog.setOnKeyListener((dialogInterface, keyCode, event) -> {
            if (keyCode != KeyEvent.KEYCODE_BACK) {
                return false;
            }
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                back.run();
            }
            return true;
        });
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // The back gesture, which does not send the back key. Registered once the dialog is shown,
            // after the callback of the dialog itself, so it's called instead.
            dialog.setOnShowListener(dialogInterface -> dialog.getOnBackInvokedDispatcher()
                    .registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, back::run));
        }
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout page = column(context);
        page.setBackgroundColor(ThemeUtils.getAppBackgroundColor());
        Toolbar toolbar = new Toolbar(context);
        toolbar.setTitle(title);
        toolbar.setTitleTextColor(ThemeUtils.getAppForegroundColor());
        toolbar.setNavigationIcon(YouTubePreferenceFragment.getBackButtonDrawable());
        toolbar.setNavigationContentDescription(str("morphe_settings_navigate_up"));
        toolbar.setNavigationOnClickListener(view -> back.run());
        toolbar.getMenu().add(str("morphe_settings_save")).setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS);
        toolbar.setOnMenuItemClickListener(item -> {
            if (menu) {
                Settings.CAPTION_SHOW_RECENT_LANGUAGES.save(recent.isChecked());
                Settings.AUTO_TRANSLATE_ADDITIONAL_LANGUAGES.save(additional.isChecked());
            }
            save.accept(List.copyOf(selected));
            changed.run();
            dialog.dismiss();
            return true;
        });
        page.addView(toolbar);
        if (mode == Mode.KNOWN || mode == Mode.SECONDARY) {
            TextView hint = secondaryLabel(context, str(mode == Mode.KNOWN
                    ? "morphe_caption_known_picker_hint" : "morphe_caption_secondary_picker_hint"));
            hint.setPaddingRelative(dp(context, 16), dp(context, 8), dp(context, 16), dp(context, 4));
            page.addView(hint);
        }
        if (menu) {
            menuOptions = column(context);
            menuOptions.addView(recent);
            menuOptions.addView(additional);
        }
        var searchParams = new LinearLayout.LayoutParams(-1, -2);
        searchParams.setMarginStart(dp(context, 16));
        searchParams.setMarginEnd(dp(context, 16));
        searchParams.topMargin = dp(context, 8);
        page.addView(search, searchParams);
        scroll = new ScrollView(context);
        rows.setPaddingRelative(dp(context, 16), 0, dp(context, 16), dp(context, 16));
        scroll.addView(rows);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        page.setFocusableInTouchMode(true);
        page.requestFocus();
        page.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        dialog.setContentView(page);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            window.setBackgroundDrawableResource(android.R.color.transparent);
            YouTubePreferenceFragment.setNavigationBarColor(window);
        }
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                int y = scroll.getScrollY();
                renderResults();
                scroll.post(() -> scroll.scrollTo(0, y));
            }
            @Override public void afterTextChanged(Editable text) {}
        });
        render();
        dialog.show();
        if (window != null) window.setLayout(-1, -1);
    }

    private boolean ordered() {
        return mode == Mode.ORDER || mode == Mode.FAVORITES;
    }

    private void render() {
        var focus = rememberFocus(rows);
        int y = scroll.getScrollY();
        rows.removeAllViews();
        if (ordered()) {
            if (mode == Mode.ORDER) {
                TextView hint = secondaryLabel(context, str("morphe_caption_language_priority_hint"));
                hint.setPaddingRelative(0, dp(context, 12), 0, dp(context, 4));
                rows.addView(hint);
            }
            heading(mode == Mode.FAVORITES ? "morphe_caption_favorites_title" : "morphe_caption_language_selected");
            for (int i = 0; i < selected.size(); i++) orderedRow(i);
            if (selected.isEmpty()) {
                heading(mode == Mode.FAVORITES ? "morphe_caption_favorites_empty" : "morphe_caption_language_order_empty");
            }
            if (mode == Mode.FAVORITES) {
                divider(rows);
                heading("morphe_caption_translation_menu_options");
                rows.addView(menuOptions);
            }
            divider(rows);
            heading("morphe_caption_language_available");
        }
        if (mode == Mode.KNOWN && !selected.isEmpty()) {
            heading("morphe_caption_language_selected");
            for (String code : selected) {
                rows.addView(check(code, CaptionLanguagePreference.label(context, code), true));
            }
        }
        rows.addView(results);
        renderResults();
        restoreScrollAndFocus(scroll, rows, y, focus);
    }

    private void renderResults() {
        results.removeAllViews();
        if (ordered() && selected.size() >= CaptionLanguage.ORDER_LIMIT) {
            results.addView(secondaryLabel(context, str("morphe_caption_language_limit", CaptionLanguage.ORDER_LIMIT)));
            return;
        }
        String filter = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        int shown = 0;
        boolean specialGroup = false;
        boolean normalGroup = false;
        for (var choice : choices) {
            String code = choice.code();
            boolean checked = selected.contains(code);
            if (checked && mode != Mode.SECONDARY) continue;
            if (!choice.label().toLowerCase(Locale.ROOT).contains(filter)
                    && !code.toLowerCase(Locale.ROOT).contains(filter)) continue;
            shown++;
            if (mode == Mode.KNOWN) {
                results.addView(check(code, choice.label(), false));
            } else if (mode == Mode.SECONDARY) {
                boolean special = "off".equals(code) || "default".equals(code);
                if (special && !specialGroup) {
                    heading(results, "morphe_caption_language_modes");
                    specialGroup = true;
                } else if (!special && !normalGroup) {
                    if (specialGroup) divider(results);
                    heading(results, "morphe_caption_language_available");
                    normalGroup = true;
                }
                RadioButton row = new RadioButton(context);
                row.setText(choice.label());
                row.setChecked(checked);
                row.setTextSize(16);
                row.setTextColor(ThemeUtils.getAppForegroundColor());
                tile(row, checked);
                row.setMinHeight(dp(context, 48));
                row.setOnClickListener(view -> {
                    selected.clear();
                    selected.add(code);
                    for (int i = 0; i < results.getChildCount(); i++) {
                        if (results.getChildAt(i) instanceof RadioButton other) {
                            other.setChecked(other == row);
                            tile(other, other == row);
                        }
                    }
                });
                results.addView(row);
            } else {
                TextView row = action(context, choice.label(), false, () -> {
                    if (selected.size() < CaptionLanguage.ORDER_LIMIT) selected.add(code);
                    render();
                });
                row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                row.setCompoundDrawablesRelative(null, null, icon(context, Icon.ADD, tone(.69f), 20), null);
                row.setTag("language:" + code);
                row.setContentDescription(str("morphe_caption_language_action",
                        str("morphe_caption_language_add"), choice.label()));
                results.addView(row);
            }
        }
        if (shown == 0) heading(results, "morphe_caption_language_no_matches");
    }

    private CheckBox check(String code, String name, boolean checked) {
        CheckBox choice = new CheckBox(context);
        choice.setMinHeight(dp(context, 48));
        choice.setText(name);
        choice.setChecked(checked);
        choice.setTextColor(ThemeUtils.getAppForegroundColor());
        choice.setTextSize(16);
        tile(choice, checked);
        choice.setOnClickListener(view -> {
            if (choice.isChecked()) selected.add(code);
            else selected.remove(code);
            render();
        });
        choice.setTag("language:" + code);
        return choice;
    }

    private void orderedRow(int index) {
        String code = selected.get(index);
        String name = CaptionLanguagePreference.label(context, code);
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView priority = secondaryLabel(context, java.text.NumberFormat.getIntegerInstance().format(index + 1));
        priority.setWidth(dp(context, 24));
        row.addView(priority);
        TextView title = label(context, name);
        row.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        title.setFocusable(true);
        title.setTag("language:" + code);
        title.setContentDescription(str("morphe_caption_language_priority_row", index + 1, name));
        title.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                if (index > 0) info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                        MOVE_UP, str("morphe_caption_language_up")));
                if (index + 1 < selected.size()) info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                        MOVE_DOWN, str("morphe_caption_language_down")));
            }

            @Override
            public boolean performAccessibilityAction(View host, int action, Bundle arguments) {
                if (action == MOVE_UP && index > 0) { move(index, index - 1); return true; }
                if (action == MOVE_DOWN && index + 1 < selected.size()) { move(index, index + 1); return true; }
                return super.performAccessibilityAction(host, action, arguments);
            }
        });
        title.setOnKeyListener((view, key, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN || !event.isAltPressed()) return false;
            if (key == KeyEvent.KEYCODE_DPAD_UP && index > 0) { move(index, index - 1); return true; }
            if (key == KeyEvent.KEYCODE_DPAD_DOWN && index + 1 < selected.size()) { move(index, index + 1); return true; }
            return false;
        });
        android.widget.ImageView handle = new android.widget.ImageView(context);
        handle.setImageDrawable(icon(context, Icon.GRIP, tone(.69f), 20));
        handle.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        handle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        handle.setOnLongClickListener(view -> view.startDragAndDrop(
                ClipData.newPlainText("", ""), new View.DragShadowBuilder(row), code, 0));
        row.addView(handle, new LinearLayout.LayoutParams(dp(context, 48), dp(context, 48)));
        TextView remove = action(context, "", false, () -> {
            selected.remove(index);
            render();
        });
        remove.setTag("remove:" + code);
        remove.setCompoundDrawablesRelative(icon(context, Icon.REMOVE, tone(.69f), 20), null, null, null);
        remove.setContentDescription(str("morphe_caption_language_action",
                str("morphe_caption_language_remove"), name));
        row.addView(remove, new LinearLayout.LayoutParams(dp(context, 48), dp(context, 48)));
        row.setOnDragListener((view, event) -> {
            if (!(event.getLocalState() instanceof String source) || !selected.contains(source)) return false;
            switch (event.getAction()) {
                case DragEvent.ACTION_DRAG_ENTERED -> view.setAlpha(.65f);
                case DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> view.setAlpha(1f);
                case DragEvent.ACTION_DROP -> {
                    view.setAlpha(1f);
                    move(selected.indexOf(source), index);
                }
                default -> { }
            }
            return true;
        });
        rows.addView(row);
    }

    private void move(int from, int to) {
        if (from == to) return;
        selected.add(to, selected.remove(from));
        render();
    }

    private void heading(String key) {
        heading(rows, key);
    }

    private void heading(LinearLayout parent, String key) {
        TextView text = secondaryLabel(context, str(key));
        medium(text);
        text.setPaddingRelative(dp(context, 8), dp(context, 12), dp(context, 8), dp(context, 4));
        parent.addView(text);
    }

    private Switch menuSwitch(String key, boolean checked) {
        return toggle(context, str(key), checked);
    }
}
