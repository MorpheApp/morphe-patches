/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5751
 * https://github.com/MorpheApp/morphe-patches/pull/7091
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.PreferenceFragment;
import android.preference.PreferenceGroup;
import android.preference.PreferenceManager;
import android.preference.PreferenceScreen;
import android.preference.TwoStatePreference;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.util.Pair;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListAdapter;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.text.Collator;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.SettingsNamePatch;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.SharedSettings;
import app.morphe.extension.shared.settings.preference.about.MorpheAboutPreference;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.LanguageDirection;

@SuppressWarnings({"unused", "deprecation"})
public abstract class AbstractPreferenceFragment extends PreferenceFragment {

    private final PreferenceNavigator navigator = new PreferenceNavigator(this);

    private static void performToggleHaptic(View view, TwoStatePreference pref) {
        int feedbackConstant = Build.VERSION.SDK_INT >= 34
                ? (pref.isChecked() ? HapticFeedbackConstants.TOGGLE_OFF : HapticFeedbackConstants.TOGGLE_ON)
                : HapticFeedbackConstants.CLOCK_TICK;
        view.performHapticFeedback(feedbackConstant);
    }

    private static class ClickDebouncer {
        private static final long FAST_CLICK_MS = 300;
        private int lastPosition = AdapterView.INVALID_POSITION;
        private long lastTimeMs;

        boolean isFastRepeat(int position) {
            final long now = SystemClock.elapsedRealtime();
            if (position == lastPosition && now - lastTimeMs < FAST_CLICK_MS) {
                return true;
            }
            lastPosition = position;
            lastTimeMs = now;
            return false;
        }
    }

    /**
     * Some custom ROMs click a list item twice for one tap: as the finger is lifted, and again
     * after the item was shown as pressed. The second click turns a switch back.
     * <p>
     * Fast taps on the same switch are all used, because the finger is lifted for each of them.
     */
    static class DuplicateClickFilter {
        private boolean fingerLifted;
        private int lastTapPosition = AdapterView.INVALID_POSITION;
        private long lastTapTimeMs;

        /**
         * Must be called before the list handles the event.
         */
        void onTouch(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_UP) fingerLifted = true;
        }

        /**
         * @return If the click is the second one of the same tap. Clicks of a keyboard or a screen reader never are.
         */
        boolean isDuplicate(int position) {
            final long now = SystemClock.elapsedRealtime();
            if (fingerLifted) {
                fingerLifted = false;
                lastTapPosition = position;
                lastTapTimeMs = now;
                return false;
            }
            final long elapsed = now - lastTapTimeMs;
            if (position != lastTapPosition || elapsed >= ClickDebouncer.FAST_CLICK_MS) return false;

            Logger.printDebug(() -> "Ignoring second click of the same tap, position: " + position
                    + " after: " + elapsed + "ms");
            return true;
        }
    }

    private class DebouncedListView extends ListView {
        private final ClickDebouncer debouncer = new ClickDebouncer();
        private final DuplicateClickFilter duplicateFilter = new DuplicateClickFilter();

        public DebouncedListView(Context context) {
            super(context);

            setId(android.R.id.list); // Required so PreferenceFragment recognizes it.

            // Match the default layout params
            setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
            ));
        }

        @Override
        public void setAdapter(ListAdapter adapter) {
            super.setAdapter(DependencyHint.wrap(adapter));
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent event) {
            duplicateFilter.onTouch(event);
            return super.onTouchEvent(event);
        }

        @Override
        public boolean performItemClick(View view, int position, long id) {
            if (duplicateFilter.isDuplicate(position)) return true;

            Object item = getAdapter().getItem(position);
            if (openDependency(item)) return true;

            if (item instanceof TwoStatePreference twoState) {
                performToggleHaptic(view, twoState);
                return super.performItemClick(view, position, id);
            }

            // Only debounce repeated taps on the same item to prevent accidental double-clicks.
            if (debouncer.isFastRepeat(position)) return true;
            return super.performItemClick(view, position, id);
        }
    }

    private class DebouncedItemClickListener implements AdapterView.OnItemClickListener {
        private final AdapterView.OnItemClickListener originalListener;
        private final ClickDebouncer debouncer = new ClickDebouncer();
        private final DuplicateClickFilter duplicateFilter = new DuplicateClickFilter();

        @SuppressLint("ClickableViewAccessibility")
        DebouncedItemClickListener(ListView listView, AdapterView.OnItemClickListener originalListener) {
            this.originalListener = originalListener;
            listView.setOnTouchListener((view, event) -> {
                duplicateFilter.onTouch(event);
                return false;
            });
        }

        @Override
        public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
            if (duplicateFilter.isDuplicate(position)) return;

            Object item = parent.getAdapter().getItem(position);
            if (openDependency(item)) return;

            if (item instanceof TwoStatePreference twoState) {
                performToggleHaptic(view, twoState);
                originalListener.onItemClick(parent, view, position, id);
                return;
            }

            // Only debounce repeated taps on the same item to prevent accidental double-clicks.
            if (debouncer.isFastRepeat(position)) return;
            originalListener.onItemClick(parent, view, position, id);
        }
    }

    @Override
    public boolean onPreferenceTreeClick(PreferenceScreen preferenceScreen, Preference preference) {
        if (preference instanceof PreferenceScreen screen) {
            Dialog dialog = screen.getDialog();
            if (dialog != null) {
                navigator.onScreenOpened(screen);
                ListView listView = dialog.findViewById(android.R.id.list);
                if (listView != null) {
                    AdapterView.OnItemClickListener originalListener = listView.getOnItemClickListener();
                    if (originalListener != null && !(originalListener instanceof DebouncedItemClickListener)) {
                        listView.setOnItemClickListener(new DebouncedItemClickListener(listView, originalListener));
                    }
                    ListAdapter adapter = listView.getAdapter();
                    ListAdapter hintAdapter = DependencyHint.wrap(adapter);
                    if (adapter != hintAdapter) {
                        listView.setAdapter(hintAdapter);
                    }
                    if (listView.getOnItemLongClickListener() == null) {
                        listView.setOnItemLongClickListener(this::onPreferenceLongClick);
                    }
                }
            }
        }
        return super.onPreferenceTreeClick(preferenceScreen, preference);
    }

    public PreferenceNavigator getNavigator() {
        return navigator;
    }

    private boolean openDependency(Object item) {
        return item instanceof Preference preference
                && DependencyHint.openDependency(preference, navigator::show);
    }

    // Path is resolved by walking from the root PreferenceScreen because
    // android.preference.Preference does not expose getParent().
    private boolean onPreferenceLongClick(AdapterView<?> parent, View view, int position, long id) {
        try {
            Object item = parent.getAdapter().getItem(position);
            if (!(item instanceof Preference preference)) return false;

            List<CharSequence> path = findPreferencePath(preference);
            if (path == null || path.isEmpty()) return false;

            String text = TextUtils.join(" > ", path);
            Utils.setClipboard(text);
            Utils.showToastShort(str("morphe_settings_menu_copy_path", text));
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "onPreferenceLongClick failure", ex);
            return false;
        }
    }

    @Nullable
    private List<CharSequence> findPreferencePath(Preference target) {
        PreferenceScreen root = getPreferenceScreen();
        if (root == null) return null;
        List<CharSequence> path = new ArrayList<>();
        path.add(SettingsNamePatch.getSettingsName());
        if (target == root) return path;
        return searchPreferencePath(root, target, path) ? path : null;
    }

    private static boolean searchPreferencePath(PreferenceGroup group, Preference target, List<CharSequence> path) {
        for (int i = 0, n = group.getPreferenceCount(); i < n; i++) {
            Preference p = group.getPreference(i);
            // NoTitlePreferenceCategory reports its first child title so it can be sorted,
            // but that title is never shown to the user and must not appear in the path.
            CharSequence title = (p instanceof NoTitlePreferenceCategory || p instanceof SettingsGroupCategory)
                    ? null : NewIndicatorSpan.removeFrom(p.getTitle());
            if (p == target) {
                if (title != null) path.add(title);
                return true;
            }
            if (p instanceof PreferenceGroup subGroup) {
                int sizeBefore = path.size();
                if (title != null) path.add(title);
                if (searchPreferencePath(subGroup, target, path)) return true;
                while (path.size() > sizeBefore) path.remove(path.size() - 1);
            }
        }
        return false;
    }

    // Cached Collator instance with its locale.
    @Nullable
    private static Locale cachedCollatorLocale;

    @Nullable
    private static Collator cachedCollator;

    public static WeakReference<AbstractPreferenceFragment> instance = new WeakReference<>(null);

    /**
     * If a changed setting requires an app restart. The restart dialog is shown when the
     * settings are closed, so multiple settings can be changed with only one restart.
     */
    private static boolean restartNeeded;

    /**
     * Setting values when the settings were opened, kept across activity/fragment recreation
     * so the user can discard changes without restarting.
     */
    @Nullable
    private static SettingsSnapshot snapshot;

    /**
     * Confirm and restart dialog button text and title.
     * Set by subclasses if Strings cannot be added as a resource.
     */
    @Nullable
    protected static CharSequence restartDialogTitle, restartDialogMessage, restartDialogButtonText, confirmDialogTitle;

    private ComponentCallbacks2 configurationListener;
    private int currentUiMode = -1;
    private static final int WRITE_TEXT_REQUEST_CODE = 45;
    private static final int READ_TEXT_REQUEST_CODE = 46;
    private static final int PICK_FOLDER_REQUEST_CODE = 47;

    /**
     * Any file can be picked for import, and a larger file is rejected instead of running out of memory.
     * The largest valid import is a series backup of 8 million characters, of at most 3 bytes each.
     */
    private static final int MAX_IMPORT_TEXT_BYTES = 24 * 1024 * 1024;
    private static final int IMPORT_BUFFER_BYTES = 8 * 1024;

    private String existingSettings = "";

    /**
     * Settings text longer than this is not fully copied by some keyboards, such as Gboard.
     */
    private static final int SETTINGS_CLIPBOARD_MAX_LENGTH = 20_000;

    /**
     * Characters not allowed in file names by FAT and some document providers.
     */
    private static final Pattern INVALID_FILE_NAME_CHARACTERS = Pattern.compile("[\\\\/:*?\"<>|]");

    private Collection<String> pendingLinesToExport = null;
    private Consumer<Boolean> pendingTextExportResult = null;
    private Consumer<String> pendingTextImportResult = null;
    private Consumer<Uri> pendingFolderResult = null;

    private EditText currentImportExportEditText;
    private Dialog currentImportExportDialog = null;
    private Dialog currentLogDialog = null;

    /**
     * The preferences save the settings, and so does other code, such as an import. Whatever saved
     * it, the preference of a changed setting shows its value again, and the others their availability.
     */
    private final SharedPreferences.OnSharedPreferenceChangeListener listener =
            (sharedPreferences, key) -> {
                try {
                    if (key == null) {
                        // Cleared, which settings never do.
                        return;
                    }
                    if (findPreference(key) instanceof SettingPreference preference) {
                        preference.updateFromSetting();
                    }

                    // Updates Preferences availability only using the status of the settings.
                    updatePreferenceScreen(getPreferenceScreen(), false);
                } catch (Exception ex) {
                    Logger.printException(() -> "OnSharedPreferenceChangeListener failure", ex);
                }
            };

    /**
     * Initialize this instance, and do any custom behavior.
     * <p>
     * To ensure all {@link Setting} instances are correctly synced to the UI,
     * it is important that subclasses make a call or otherwise reference their Settings class bundle
     * so all app specific {@link Setting} instances are loaded before this method returns.
     */
    protected void initialize() {
        String preferenceResourceName;
        if (SharedSettings.SHOW_MENU_ICONS.get()) {
            preferenceResourceName = Utils.appIsUsingBoldIcons()
                    ? "morphe_prefs_icons_bold"
                    : "morphe_prefs_icons";
        } else {
            preferenceResourceName = "morphe_prefs";
        }

        final var identifier = ResourceUtils.getIdentifier(ResourceType.XML, preferenceResourceName);
        if (identifier == 0) return;
        addPreferencesFromResource(identifier);

        PreferenceScreen screen = getPreferenceScreen();
        // Before sorting, which goes by the translated titles.
        PreferenceTranslations.translate(getResources(), identifier, screen);
        sortPreferenceGroups(screen);
        Utils.setPreferenceTitlesToMultiLine(screen);
    }

    /**
     * Syncs all UI Preferences to any {@link Setting} they represent.
     *
     * @param updateValues If the preferences show the values of the settings again,
     *                     and not only their availability.
     */
    private void updatePreferenceScreen(PreferenceGroup group, boolean updateValues) {
        // Alternatively this could iterate through all Settings and check for any matching Preferences,
        // but there are many more Settings than UI preferences so it's more efficient to only check
        // the Preferences.
        for (int i = 0, prefCount = group.getPreferenceCount(); i < prefCount; i++) {
            Preference pref = group.getPreference(i);
            if (pref instanceof PreferenceGroup subGroup) {
                updatePreferenceScreen(subGroup, updateValues);
            } else if (pref.hasKey()) {
                if (updateValues && pref instanceof SettingPreference settingPreference) {
                    settingPreference.updateFromSetting();
                    continue;
                }

                String key = pref.getKey();
                Setting<?> setting = Setting.getSettingFromPath(key);
                if (setting != null) {
                    pref.setEnabled(setting.isAvailable());
                }
            }
        }
    }

    /**
     * Clicks a preference as if its row was tapped. A nested PreferenceScreen opens its screen.
     *
     * @param preference The preference to click.
     * @param rootScreen The main screen of the fragment that holds the preference.
     */
    @SuppressWarnings("all")
    public static void performClick(Preference preference, PreferenceScreen rootScreen) {
        try {
            Method m = Preference.class.getDeclaredMethod("performClick", PreferenceScreen.class);
            m.setAccessible(true);
            m.invoke(preference, rootScreen);
        } catch (Exception e) {
            Logger.printException(() -> "Failed to invoke performClick()", e);
        }
    }

    /**
     * Marks that a changed setting requires an app restart.
     * The restart dialog is shown when the settings are closed.
     */
    public static void setRestartNeeded() {
        restartNeeded = true;
    }

    /**
     * Keeps the current value of a setting if the user discards changes when closing the settings.
     * For a setting whose value describes a file that was already replaced.
     */
    public static void keepWhenDiscarded(Setting<?> setting) {
        SettingsSnapshot current = snapshot;
        if (current != null) {
            current.forget(setting);
        }
    }

    /**
     * Shows the restart dialog if a changed setting requires an app restart.
     * Must be called when the user closes the settings.
     *
     * @param closeSettings Closes the settings after the changes are discarded.
     *                      Runs with no restart needed, so it may call this method again.
     * @return If the dialog is shown, and the settings must not close yet.
     */
    public static boolean showRestartDialogIfNeeded(Context context, Runnable closeSettings) {
        if (!restartNeeded) {
            snapshot = null;
            return false;
        }
        restartNeeded = false;

        showRestartDialog(context, closeSettings);
        return true;
    }

    /**
     * Shows a dialog that restarts the app when it is closed in any way,
     * including the back button.
     */
    public static void showRestartDialog(Context context) {
        showRestartDialog(context, null);
    }

    private static void showRestartDialog(Context context, @Nullable Runnable onDiscard) {
        Utils.verifyOnMainThread();
        if (restartDialogTitle == null) {
            restartDialogTitle = str("morphe_settings_restart_title");
        }
        if (restartDialogMessage == null) {
            restartDialogMessage = str("morphe_settings_restart_dialog_message");
        }
        if (restartDialogButtonText == null) {
            restartDialogButtonText = str("morphe_settings_restart");
        }

        final SettingsSnapshot snapshotToDiscard = onDiscard != null ? snapshot : null;
        final boolean[] discarded = {false};
        CustomDialog.Builder builder = new CustomDialog.Builder(context)
                .setTitle(restartDialogTitle)
                .setMessage(restartDialogMessage)
                .setOkButton(restartDialogButtonText);
        if (snapshotToDiscard != null) {
            builder.setCancelButton(str("morphe_settings_discard_changes"), () -> discarded[0] = true);
        }

        Dialog dialog = builder.build().getDialog();
        dialog.setOnDismissListener(d -> {
            if (discarded[0] && snapshotToDiscard != null && onDiscard != null) {
                snapshotToDiscard.restore();
                snapshot = null;
                // Restoring a value may trigger a preference listener that marks a restart as needed.
                restartNeeded = false;
                onDiscard.run();
            } else {
                Utils.restartApp(context);
            }
        });
        dialog.show();
    }

    /**
     * Import / Export Subroutines
     */
    public void showImportExportTextDialog() {
        try {
            if (currentImportExportDialog != null && currentImportExportDialog.isShowing()) {
                return;
            }

            Activity context = getActivity();
            // Must set text before showing dialog,
            // otherwise text is non-selectable if this preference is later reopened.
            existingSettings = Setting.exportToJson(context);
            showExportWarningIfNeeded(context);
            currentImportExportEditText = getEditText(context);

            Button buttonExport = CustomDialog.createButton(context,
                    str("morphe_settings_export_file"), this::exportActivity);
            Button buttonImport = CustomDialog.createButton(context,
                    str("morphe_settings_import_file"), this::importActivity);

            // Create a custom dialog with the EditText.
            CustomDialog customDialog = new CustomDialog.Builder(context)
                    .setTitle(str("morphe_pref_import_export_title"))
                    .setEditText(currentImportExportEditText)
                    .addContent(CustomDialog.createButtonRow(context, buttonExport, buttonImport))
                    .setOkButton(str("morphe_settings_save"),
                            () -> importSettingsText(currentImportExportEditText.getText().toString()))
                    .setCancelButton()
                    // Show the user the settings in JSON format.
                    .setNeutralButton(str("morphe_settings_copy"),
                            () -> copySettingsText(currentImportExportEditText.getText().toString()))
                    .build();

            currentImportExportDialog = customDialog.getDialog();

            customDialog.getDialog().setOnDismissListener(d -> {
                currentImportExportEditText = null;
                currentImportExportDialog = null;
            });

            // If there are no settings yet, then show the on-screen keyboard and bring focus to
            // the edit text. This makes it easier to paste saved settings after a reinstallation.
            customDialog.getDialog().setOnShowListener(dialogInterface -> {
                if (existingSettings.isEmpty() && currentImportExportEditText != null) {
                    currentImportExportEditText.postDelayed(() -> {
                        if (currentImportExportEditText != null) {
                            currentImportExportEditText.requestFocus();
                            InputMethodManager imm =(InputMethodManager) context.getSystemService(
                                    Context.INPUT_METHOD_SERVICE);
                            if (imm != null) imm.showSoftInput(
                                    currentImportExportEditText, InputMethodManager.SHOW_IMPLICIT);
                        }
                    }, 100);
                }
            });

            // Show the dialog.
            customDialog.show();
        } catch (Exception ex) {
            Logger.printException(() -> "showImportExportTextDialog failure", ex);
        }
    }

    /**
     * Warns that the export contains private data, unless the user dismissed the warning.
     */
    private static void showExportWarningIfNeeded(Activity context) {
        if (SharedSettings.HIDE_EXPORT_WARNING.get() || !Setting.exportIncludesSensitiveSettings()) {
            return;
        }

        CustomDialog customDialog = new CustomDialog.Builder(context)
                .setMessage(str("morphe_settings_export_private_data_warning"))
                .setOkButton()
                .setNeutralButton(str("morphe_do_not_show_again"), () -> SharedSettings.HIDE_EXPORT_WARNING.save(true))
                .build();
        customDialog.getDialog().setCancelable(false);
        customDialog.show();
    }

    private EditText getEditText(Context context) {
        EditText editText = new EditText(context);
        editText.setText(existingSettings);
        editText.setAutofillHints((String) null);
        editText.setInputType(InputType.TYPE_CLASS_TEXT |
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS |
                InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        editText.setSingleLine(false);
        editText.setTextSize(14);
        return editText;
    }

    /**
     * @param kind What is exported, such as the settings or the debug logs.
     * @return App name, kind and date, suggested as the name of an exported file.
     */
    public static String exportFileName(String kind) {
        return exportFileName(kind, false);
    }

    /**
     * @param includeVersions If the app version and the patches version are added after the date,
     *                        so exports of different versions can be told apart.
     */
    private static String exportFileName(String kind, boolean includeVersions) {
        String appName = Utils.getApplicationName().replaceAll("\\s+", "_");
        String date = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());

        String fileName = appName + "_" + kind + "_" + date;
        if (includeVersions) {
            fileName += " (" + Utils.getAppVersionName() + " - " + Utils.getPatchesReleaseVersion() + ")";
        }

        return INVALID_FILE_NAME_CHARACTERS.matcher(fileName).replaceAll("_") + ".txt";
    }

    public void exportActivity() {
        exportSettingsText(currentImportExportEditText != null
                ? currentImportExportEditText.getText().toString()
                : existingSettings);
    }

    private void exportSettingsText(String textToExport) {
        exportTextActivity(exportFileName("Settings", true), textToExport, success -> showLocalizedToast(
                success ? "morphe_settings_export_file_success" : "morphe_settings_export_file_failed",
                success ? "Settings exported successfully" : "Failed to export settings"));
    }

    /**
     * Copies the settings text to the clipboard. If the text is too large for some keyboards
     * to copy, then the user is asked to export to a file or copy only part of the settings.
     */
    private void copySettingsText(String settingsText) {
        try {
            if (settingsText.length() <= SETTINGS_CLIPBOARD_MAX_LENGTH) {
                Utils.setClipboard(settingsText);
                return;
            }

            // Only offer a partial copy if the text can be parsed.
            JSONObject json = parseSettingsText(settingsText);

            CustomDialog.Builder builder = new CustomDialog.Builder(getActivity())
                    .setTitle(str("morphe_settings_copy_too_large_title"))
                    .setMessage(str("morphe_settings_copy_too_large_message"))
                    .setOkButton(str("morphe_settings_export_file"),
                            () -> exportSettingsText(settingsText))
                    .setCancelButton();
            if (json != null) {
                builder.setNeutralButton(str("morphe_settings_copy_without_large"),
                        () -> copySettingsWithoutLargest(json));
            }
            builder.build().show();
        } catch (Exception ex) {
            Logger.printException(() -> "copySettingsText failure", ex);
        }
    }

    /**
     * Removes the largest settings, from largest to smallest, until the text
     * fits the clipboard limit, then copies the remaining settings.
     */
    private static void copySettingsWithoutLargest(JSONObject json) {
        try {
            Map<String, Integer> keySizes = new HashMap<>();
            for (Iterator<String> it = json.keys(); it.hasNext(); ) {
                String key = it.next();
                keySizes.put(key, new JSONObject().put(key, json.get(key)).toString().length());
            }
            List<String> keysSortedBySize = new ArrayList<>(keySizes.keySet());
            keysSortedBySize.sort(Comparator.comparing(keySizes::get, Comparator.reverseOrder()));

            List<String> excludedKeys = new ArrayList<>();
            String text = formatSettingsJson(json);
            for (String key : keysSortedBySize) {
                if (text.length() <= SETTINGS_CLIPBOARD_MAX_LENGTH) {
                    break;
                }
                json.remove(key);
                excludedKeys.add(key);
                text = formatSettingsJson(json);
            }

            Utils.setClipboard(text);
            Utils.showToastLong(str("morphe_settings_copy_without_large_success",
                    TextUtils.join(", ", excludedKeys)));
        } catch (Exception ex) {
            Logger.printException(() -> "copySettingsWithoutLargest failure", ex);
        }
    }

    /**
     * @return The settings text as JSON, or null if the text is not valid JSON.
     */
    @Nullable
    public static JSONObject parseSettingsText(String settingsText) {
        // Same parsing as Setting.importFromJSON(), which accepts the text without outer braces.
        String text = settingsText.trim();
        if (text.endsWith(",")) {
            text = text.substring(0, text.length() - 1);
        }
        if (!text.startsWith("{")) {
            text = "{\n" + text + "\n}";
        }

        try {
            return new JSONObject(text);
        } catch (JSONException ex) {
            Logger.printInfo(() -> "Settings text is not valid JSON", ex);
            return null;
        }
    }

    /**
     * @return The JSON in the same format as Setting.exportToJson().
     */
    private static String formatSettingsJson(JSONObject json) throws JSONException {
        if (json.length() == 0) {
            return "";
        }

        String text = json.toString(0);
        if (text.startsWith("{") && text.endsWith("}")) {
            text = text.substring(1, text.length() - 1);
        }
        return text.replaceAll("^\\n+", "").replaceAll("\\n+$", "") + ",";
    }

    public void importActivity() {
        importTextActivity(text -> {
            if (text == null) {
                showLocalizedToast(
                        "morphe_settings_import_file_failed",
                        "Failed to import settings");
                return;
            }

            if (currentImportExportEditText != null) {
                currentImportExportEditText.setText(text);
                showLocalizedToast("morphe_settings_import_file_success",
                        "Settings imported successfully, tap Save to apply");
            } else {
                importSettingsText(text);
            }
        });
    }

    /**
     * Opens the file picker to save arbitrary text, for preferences that have
     * their own import and export dialog.
     *
     * @param fileName Name suggested to the user.
     * @param text     Text to write.
     * @param onResult Called with the result, or not called if the user picks no file.
     */
    public void exportTextActivity(String fileName, String text, Consumer<Boolean> onResult) {
        exportLinesActivity(fileName, List.of(text), onResult);
    }

    /**
     * Opens the file picker to stream a collection of lines directly to a file
     * without concatenating them into a single String in memory first.
     *
     * @param fileName Name suggested to the user.
     * @param lines    Lines to write.
     * @param onResult Called with the result, or not called if the user picks no file.
     */
    public void exportLinesActivity(String fileName, Collection<String> lines, Consumer<Boolean> onResult) {
        try {
            pendingLinesToExport = lines;
            pendingTextExportResult = onResult;

            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("text/plain");
            intent.putExtra(Intent.EXTRA_TITLE, fileName);
            startActivityForResult(intent, WRITE_TEXT_REQUEST_CODE);
        } catch (Exception ex) {
            Logger.printException(() -> "exportLinesActivity failure", ex);
        }
    }

    /**
     * Opens the file picker to read arbitrary text, for preferences that have
     * their own import and export dialog.
     *
     * @param onResult Called with the text read, or null if it could not be read.
     *                 Not called if the user picks no file.
     */
    public void importTextActivity(Consumer<String> onResult) {
        try {
            pendingTextImportResult = onResult;

            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            startActivityForResult(intent, READ_TEXT_REQUEST_CODE);
        } catch (Exception ex) {
            Logger.printException(() -> "importTextActivity failure", ex);
        }
    }

    /**
     * Opens the folder picker, for preferences that save files to a folder.
     *
     * @param onResult Called with the tree uri of the folder. Not called if the user picks no folder.
     */
    public void pickFolderActivity(Consumer<Uri> onResult) {
        try {
            pendingFolderResult = onResult;

            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            startActivityForResult(intent, PICK_FOLDER_REQUEST_CODE);
        } catch (Exception ex) {
            Logger.printException(() -> "pickFolderActivity failure", ex);
        }
    }

    private void saveTextToUri(Uri uri) {
        if (pendingTextExportResult == null || pendingLinesToExport == null) return;

        Consumer<Boolean> onResult = pendingTextExportResult;
        Collection<String> lines = pendingLinesToExport;
        pendingLinesToExport = null;
        pendingTextExportResult = null;

        Context context = getContext().getApplicationContext();
        // Written off the main thread, because the document provider can upload the file first.
        Utils.runOnBackgroundThread(() -> {
            boolean success = false;
            try (OutputStream out = context.getContentResolver().openOutputStream(uri, "rwt");
                 BufferedWriter writer = out != null
                         ? new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8))
                         : null) {
                if (writer != null) {
                    boolean first = true;
                    for (String line : lines) {
                        if (!first) {
                            writer.newLine();
                        }
                        writer.write(line);
                        first = false;
                    }
                    writer.flush();
                    success = true;
                }
            } catch (Exception ex) {
                Logger.printException(() -> "saveTextToUri failure", ex);
            }

            final boolean saved = success;
            Utils.runOnMainThread(() -> onResult.accept(saved));
        });
    }

    private void readTextFromUri(Uri uri) {
        if (pendingTextImportResult == null) return;

        Consumer<String> onResult = pendingTextImportResult;
        pendingTextImportResult = null;

        Context context = getContext().getApplicationContext();
        // Read off the main thread, because the document provider can download the file first.
        Utils.runOnBackgroundThread(() -> {
            String text = null;
            try (InputStream in = context.getContentResolver().openInputStream(uri)) {
                if (in != null) {
                    text = readImportText(in);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "readTextFromUri failure", ex);
            }

            String importedText = text;
            Utils.runOnMainThread(() -> {
                // The text is shown in the settings, which can be closed while the file is read.
                if (isAdded()) {
                    onResult.accept(importedText);
                }
            });
        });
    }

    /**
     * @return The text of the stream, or null if it is larger than {@link #MAX_IMPORT_TEXT_BYTES}.
     */
    @Nullable
    @SuppressWarnings("CharsetObjectCanBeUsed")
    private static String readImportText(InputStream in) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[IMPORT_BUFFER_BYTES];
        int read;
        while ((read = in.read(buffer)) != -1) {
            if (bytes.size() + read > MAX_IMPORT_TEXT_BYTES) {
                Logger.printInfo(() -> "Import file is too large");
                return null;
            }
            bytes.write(buffer, 0, read);
        }

        return bytes.toString(StandardCharsets.UTF_8.name());
    }

    private void exportToClipboard(String logsToExport) {
        try {
            if (!Logger.isDebugEnabled()) {
                Utils.showToastShort(str("morphe_debug_logs_disabled"));
                return;
            }

            if (logsToExport == null || logsToExport.isBlank()) {
                Utils.showToastShort(str("morphe_debug_logs_none_found"));
                return;
            }

            Utils.showToastShort(str("morphe_debug_logs_copied_to_clipboard"));
            Utils.setClipboard(logsToExport);

        } catch (Exception ex) {
            String errorMessage = String.format(str("morphe_debug_logs_failed_to_export"), ex.getMessage());
            Utils.showToastLong(errorMessage);
            Logger.printDebug(() -> errorMessage, ex);
        }
    }

    private void exportToFile(Collection<String> logsToExport) {
        if (!Logger.isDebugEnabled() || logsToExport == null || logsToExport.isEmpty()) {
            Utils.showToastShort(str("morphe_debug_logs_none_found"));
            return;
        }

        List<String> snapshot = new ArrayList<>(logsToExport);

        exportLinesActivity(exportFileName("Debug_Logs"), snapshot, success -> showLocalizedToast(
                success ? "morphe_debug_export_logs_success" : "morphe_debug_export_logs_failed",
                success ? "Debug logs exported successfully" : "Failed to export debug logs"));
    }

    private static class LogAdapter extends BaseAdapter {
        private final List<String> allLogs;
        private final List<String> filteredLogs;
        private final Context context;
        private String query = "";

        LogAdapter(Context context, Collection<String> logs) {
            this.context = context;
            this.allLogs = new ArrayList<>(logs);
            this.filteredLogs = new ArrayList<>(this.allLogs);
        }

        void filter(String q) {
            this.query = q.trim().toLowerCase(Locale.ROOT);
            filteredLogs.clear();
            if (query.isEmpty()) {
                filteredLogs.addAll(allLogs);
            } else {
                for (String log : allLogs) {
                    if (log.toLowerCase(Locale.ROOT).contains(query)) {
                        filteredLogs.add(log);
                    }
                }
            }
            notifyDataSetChanged();
        }

        void clearLogs() {
            allLogs.clear();
            filteredLogs.clear();
            notifyDataSetChanged();
        }

        /**
         * @return Only the logs matching the current search filter, capped at
         *         {@link Logger#CLIPBOARD_MAX_LENGTH} to respect Android's Binder transaction limit.
         */
        String getFilteredLogsString() {
            if (filteredLogs.isEmpty()) {
                return "";
            }

            int totalChars = 0;
            int startIndex = filteredLogs.size() - 1;
            for (; startIndex >= 0; startIndex--) {
                int entryLength = filteredLogs.get(startIndex).length() + 1;
                if (totalChars + entryLength > Logger.CLIPBOARD_MAX_LENGTH) {
                    break;
                }
                totalChars += entryLength;
            }

            boolean truncated = startIndex >= 0;
            int actualStart = truncated ? startIndex + 1 : 0;

            StringBuilder sb = new StringBuilder(totalChars + 64);
            if (truncated) {
                sb.append("... [Truncated older logs to fit clipboard limit] ...\n");
            }
            for (int i = actualStart, size = filteredLogs.size(); i < size; i++) {
                if (i > actualStart) sb.append('\n');
                sb.append(filteredLogs.get(i));
            }
            return sb.toString();
        }

        @Override public int getCount() { return filteredLogs.size(); }
        @Override public Object getItem(int position) { return filteredLogs.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            TextView textview;
            if (convertView == null) {
                textview = new TextView(context);
                textview.setTextSize(12);
                textview.setPadding(Dim.dp4, Dim.dp4, Dim.dp4, Dim.dp4);
                textview.setTextIsSelectable(true);
            } else {
                textview = (TextView) convertView;
            }

            String line = filteredLogs.get(position);

            if (query.isEmpty()) {
                textview.setText(line);
            } else {
                SpannableStringBuilder ssb = new SpannableStringBuilder(line);
                String lowerLine = line.toLowerCase(Locale.ROOT);
                int index = lowerLine.indexOf(query);
                while (index >= 0) {
                    ssb.setSpan(new BackgroundColorSpan(Color.LTGRAY),
                            index, index + query.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    ssb.setSpan(new ForegroundColorSpan(Color.BLACK),
                            index, index + query.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    index = lowerLine.indexOf(query, index + query.length());
                }
                textview.setText(ssb);
            }
            return textview;
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    public void showLogDialog() {
        try {
            if (currentLogDialog != null && currentLogDialog.isShowing()) {
                return;
            }

            Context context = getContext();
            if (!Logger.isDebugEnabled()) {
                Utils.showToastShort(str("morphe_debug_logs_disabled"));
                return;
            }

            if (Logger.getLogBuffer().isEmpty()) {
                Utils.showToastShort(str("morphe_debug_logs_none_found"));
                Logger.clearLogBufferData();
                return;
            }

            ListView logViewer = new ListView(context);
            LogAdapter logAdapter = new LogAdapter(context, Logger.getLogBuffer());
            logViewer.setAdapter(logAdapter);
            logViewer.setDividerHeight(0);
            logViewer.setPadding(0, Dim.dp4, 0, Dim.dp4);
            logViewer.setOverScrollMode(View.OVER_SCROLL_NEVER);
            logViewer.setBackground(CustomDialog.createCardBackground());
            logViewer.setClipToOutline(true);

            CustomDialog customDialog = new CustomDialog.Builder(context)
                    .setTitle(str("morphe_debug_export_logs_title"))
                    .setOkButton(str("morphe_settings_copy"),
                            () -> exportToClipboard(logAdapter.getFilteredLogsString()))
                    .setCancelButton()
                    .setNeutralButton(str("morphe_settings_clear"), () -> {
                        Logger.clearLogBufferData();
                        logAdapter.clearLogs();
                    })
                    .build();

            currentLogDialog = customDialog.getDialog();
            currentLogDialog.setOnDismissListener(d -> currentLogDialog = null);

            int margin = Dim.dp(16);

            Handler searchHandler = new Handler(Looper.getMainLooper());
            Runnable[] searchRunnable = {null};

            EditText searchBar = CustomDialog.createSearchBar(context,
                    str("morphe_debug_logs_search_hint"), query -> {
                        if (searchRunnable[0] != null) {
                            searchHandler.removeCallbacks(searchRunnable[0]);
                        }
                        searchRunnable[0] = () -> logAdapter.filter(query);
                        searchHandler.postDelayed(searchRunnable[0], 200);
                    });

            LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            searchParams.setMargins(0, 0, 0, Dim.dp8);
            searchBar.setLayoutParams(searchParams);

            LinearLayout fileButtonsContainer = new LinearLayout(context);
            fileButtonsContainer.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams fbParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            fbParams.setMargins(0, margin, 0, 0);
            fileButtonsContainer.setLayoutParams(fbParams);

            Button buttonExport = CustomDialog.createButton(context,
                    str("morphe_settings_export_file"), () -> {
                        exportToFile(logAdapter.filteredLogs);
                        customDialog.dismiss();
                    });

            LinearLayout.LayoutParams buttonExportParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Dim.dp36);
            buttonExport.setLayoutParams(buttonExportParams);
            fileButtonsContainer.addView(buttonExport);

            LinearLayout.LayoutParams listParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.0f);
            listParams.setMargins(0, 0, 0, 0);
            logViewer.setLayoutParams(listParams);

            customDialog.addContent(searchBar);
            customDialog.addContent(logViewer);
            customDialog.addContent(fileButtonsContainer);

            customDialog.show();

        } catch (Exception ex) {
            Logger.printException(() -> "showLogDialog failure", ex);
        }
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        DebouncedListView listView = new DebouncedListView(getActivity());
        listView.setOnItemLongClickListener(this::onPreferenceLongClick);
        LanguageDirection.apply(listView);
        return listView;
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == WRITE_TEXT_REQUEST_CODE && resultCode == Activity.RESULT_OK && data != null) {
            saveTextToUri(data.getData());
        } else if (requestCode == READ_TEXT_REQUEST_CODE && resultCode == Activity.RESULT_OK && data != null) {
            readTextFromUri(data.getData());
        } else if (requestCode == PICK_FOLDER_REQUEST_CODE && resultCode == Activity.RESULT_OK && data != null
                && data.getData() != null && pendingFolderResult != null) {
            pendingFolderResult.accept(data.getData());
        }
    }

    protected static void showLocalizedToast(String resourceKey, String fallbackMessage) {
        if (ResourceUtils.getIdentifier(ResourceType.STRING, resourceKey) != 0) {
            Utils.showToastLong(str(resourceKey));
        } else {
            Utils.showToastLong(fallbackMessage);
        }
    }

    protected String prepareImportedSettings(String replacementSettings) {
        return replacementSettings;
    }

    private void importSettingsText(String replacementSettings) {
        try {
            replacementSettings = prepareImportedSettings(replacementSettings);
            existingSettings = Setting.exportToJson(null);
            if (replacementSettings.equals(existingSettings)) {
                return;
            }
            final boolean rebootNeeded = Setting.importFromJSON(getActivity(), replacementSettings);
            if (rebootNeeded) {
                setRestartNeeded();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "importSettingsText failure", ex);
        }
    }

    @SuppressLint("ResourceType")
    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        currentUiMode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        instance = new WeakReference<>(this);

        configurationListener = new ComponentCallbacks2() {
            @SuppressLint("ChromeOsOnConfigurationChanged")
            @Override
            public void onConfigurationChanged(@NonNull Configuration newConfig) {
                int newUiMode = newConfig.uiMode & Configuration.UI_MODE_NIGHT_MASK;
                if (currentUiMode != -1 && newUiMode != currentUiMode) {
                    currentUiMode = newUiMode;
                    Utils.setIsDarkModeEnabled(newUiMode == Configuration.UI_MODE_NIGHT_YES);

                    Activity activity = getActivity();
                    if (activity != null) {
                        Intent intent = activity.getIntent();
                        intent.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION);
                        // Activity is recreated and not closed, so do not show the restart dialog or drop the snapshot yet.
                        final boolean restartWasNeeded = restartNeeded;
                        final SettingsSnapshot savedSnapshot = snapshot;
                        restartNeeded = false;
                        activity.finish();
                        restartNeeded = restartWasNeeded;
                        snapshot = savedSnapshot;
                        activity.overridePendingTransition(0, 0);
                        startActivity(intent);
                        activity.overridePendingTransition(0, 0);
                    }
                }
            }

            @Override
            public void onLowMemory() {}

            @Override
            public void onTrimMemory(int level) {}
        };
        getActivity().getApplicationContext().registerComponentCallbacks(configurationListener);

        try {
            PreferenceManager preferenceManager = getPreferenceManager();
            preferenceManager.setSharedPreferencesName(Setting.preferences.name);

            // Must initialize before adding change listener,
            // otherwise the syncing of Setting -> UI
            // causes a callback to the listener even though nothing changed.
            initialize();
            if (snapshot == null) {
                snapshot = new SettingsSnapshot();
            }
            // Updates all Preferences values and their availability using the current values of the settings.
            updatePreferenceScreen(getPreferenceScreen(), true);

            preferenceManager.getSharedPreferences().registerOnSharedPreferenceChangeListener(listener);
        } catch (Exception ex) {
            Logger.printException(() -> "onCreate() failure", ex);
        }
    }

    @Override
    public void onDestroy() {
        if (instance.get() == this) {
            instance = new WeakReference<>(null);
        }
        if (configurationListener != null && getActivity() != null) {
            getActivity().getApplicationContext().unregisterComponentCallbacks(configurationListener);
        }
        getPreferenceManager().getSharedPreferences().unregisterOnSharedPreferenceChangeListener(listener);
        super.onDestroy();
    }

    /**
     * Sorts a {@link PreferenceGroup} and all nested subgroups by title or key.
     * <p>
     * The sort order is controlled by the {@link Sort} suffix present in the preference key.
     * Preferences without a key or without a {@link Sort} suffix remain in their original order.
     * <p>
     * Sorting is performed using {@link Collator} with the current user locale,
     * ensuring correct alphabetical ordering for all supported languages
     * (e.g., Ukrainian "і", German "ß", French accented characters, etc.).
     *
     * @param group the {@link PreferenceGroup} to sort
     */
    @SuppressWarnings("deprecation")
    protected static void sortPreferenceGroups(PreferenceGroup group) {
        Sort groupSort = Sort.fromKey(group.getKey(), Sort.UNSORTED);
        List<Pair<String, Preference>> preferences = new ArrayList<>();
        List<Preference> titledCategories = new ArrayList<>();

        // Get cached Collator for locale-aware string comparison.
        Collator collator = getCollator();

        for (int i = 0, prefCount = group.getPreferenceCount(); i < prefCount; i++) {
            Preference preference = group.getPreference(i);

            Sort preferenceSort;
            if (preference instanceof PreferenceGroup subGroup) {
                sortPreferenceGroups(subGroup);

                if (groupSort != Sort.UNSORTED && preference instanceof PreferenceCategory) {
                    // Titled sections keep the order they are declared in, below the other preferences.
                    titledCategories.add(preference);
                    continue;
                }

                preferenceSort = groupSort; // Sort value for groups is for it's content, not itself.
            } else {
                // Allow individual preferences to set a key sorting.
                // Used to force a preference to the top or bottom of a group.
                preferenceSort = Sort.fromKey(preference.getKey(), groupSort);
            }

            String sortValue;
            switch (preferenceSort) {
                case BY_TITLE:
                    sortValue = Utils.removePunctuationToLowercase(NewIndicatorSpan.removeFrom(preference.getTitle()));
                    break;
                case BY_KEY:
                    String key = preference.getKey();
                    if (key == null) {
                        if (preference instanceof NoTitlePreferenceCategory noTitlePref) {
                            // Use first preference and not the category.
                            key = noTitlePref.getPreference(0).getKey();
                        } else {
                            throw new IllegalStateException(
                                    "Group is sort by key but preference has null key: " + preference
                            );
                        }
                    }
                    sortValue = key;
                    break;
                case UNSORTED:
                    continue; // Keep original sorting.
                default:
                    throw new IllegalStateException();
            }

            preferences.add(new Pair<>(sortValue, preference));
        }

        // Sort the list using locale-specific collation rules.
        preferences.sort((pair1, pair2)
                -> collator.compare(pair1.first, pair2.first));

        // Reassign order values to reflect the new sorted sequence
        int index = 0;
        for (Pair<String, Preference> pair : preferences) {
            int order = index++;
            Preference pref = pair.second;

            // Move any screens, intents, and the one off About preference to the top.
            if (pref instanceof PreferenceScreen || pref instanceof MorpheAboutPreference
                    || pref.getIntent() != null) {
                // Any arbitrary large number.
                order -= 1000;
            }

            pref.setOrder(order);
        }

        for (Preference category : titledCategories) {
            category.setOrder(index++);
        }
    }

    /**
     * {@link PreferenceScreen} and {@link PreferenceGroup} sorting styles.
     */
    private enum Sort {
        /**
         * Sort by the localized preference title.
         */
        BY_TITLE("_sort_by_title"),

        /**
         * Sort by the preference keys.
         */
        BY_KEY("_sort_by_key"),

        /**
         * Unspecified sorting.
         */
        UNSORTED("_sort_by_unsorted");

        final String keySuffix;

        Sort(String keySuffix) {
            this.keySuffix = keySuffix;
        }

        static Sort fromKey(@Nullable String key, Sort defaultSort) {
            if (key != null) {
                for (Sort sort : values()) {
                    if (key.endsWith(sort.keySuffix)) {
                        return sort;
                    }
                }
            }
            return defaultSort;
        }
    }

    /**
     * Returns a cached Collator for the current locale, or creates a new one if locale changed.
     */
    private static Collator getCollator() {
        Locale currentLocale = BaseSettings.MORPHE_LANGUAGE.get().getLocale();

        if (cachedCollator == null || !currentLocale.equals(cachedCollatorLocale)) {
            cachedCollatorLocale = currentLocale;
            cachedCollator = Collator.getInstance(currentLocale);
            cachedCollator.setStrength(Collator.SECONDARY); // Case-insensitive, diacritic-insensitive.
        }

        return cachedCollator;
    }

    /**
     * Fixes the edge-to-edge dialog of a sub-page, with padding for the system bars.
     * <a href="https://developer.android.com/develop/ui/views/layout/edge-to-edge#system-bars-insets">Documentation</a>
     */
    protected static void addSystemBarsPadding(View dialogRoot) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return;
        }

        dialogRoot.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets statusInsets = insets.getInsets(WindowInsets.Type.statusBars());
            Insets navInsets = insets.getInsets(WindowInsets.Type.navigationBars());
            Insets cutoutInsets = insets.getInsets(WindowInsets.Type.displayCutout());

            // Apply padding for display cutout in landscape,
            // and in portrait if the status bar is hidden.
            view.setPadding(
                    cutoutInsets.left,
                    Math.max(statusInsets.top, cutoutInsets.top),
                    cutoutInsets.right,
                    navInsets.bottom
            );
            return insets;
        });
        dialogRoot.requestApplyInsets();
    }
}
