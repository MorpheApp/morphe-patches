/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.sponsorblock;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.sponsorblock.SponsorBlockHelpers;
import app.morphe.extension.shared.sponsorblock.objects.CategoryBehaviour;
import app.morphe.extension.shared.sponsorblock.objects.SegmentCategory;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.youtube.settings.Settings;

public class SponsorBlockSettings {

    public static final Setting.ImportExportCallback SB_IMPORT_EXPORT_CALLBACK = new Setting.ImportExportCallback() {
        @Override
        public void settingsImported(@Nullable Activity context) {
            SegmentCategory.loadAllCategoriesFromSettings();
        }
        @Override
        public void settingsExported(@Nullable Activity context) {
            showExportWarningIfNeeded(context);
        }
    };

    private interface ImportAction {
        void run() throws Exception;
    }

    /**
     * Runs a single import step. A failure is logged and added to the errors,
     * so one invalid or missing value does not stop the rest of the import.
     */
    private static void importValue(List<String> errors, String name, ImportAction action) {
        try {
            action.run();
        } catch (Exception ex) {
            // Use info level, as the errors are shown to the user.
            Logger.printInfo(() -> "Failed to import: " + name, ex);
            errors.add(name + ": " + ex.getMessage());
        }
    }

    /**
     * Reads a whole number. getInt would silently narrow NaN to 0
     * and huge values to Integer.MAX_VALUE.
     */
    private static int getInteger(JSONObject json, String key, int minimum) throws JSONException {
        final double value = json.getDouble(key);
        if (!Double.isFinite(value) || value != Math.floor(value)
                || value < minimum || value > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("invalid " + key + ": " + value);
        }
        return (int) value;
    }

    public static void importDesktopSettings(String json) {
        Utils.verifyOnMainThread();
        final JSONObject settingsJson;
        try {
            settingsJson = new JSONObject(json);
        } catch (Exception ex) {
            Logger.printInfo(() -> "failed to import settings", ex); // Use info level, as we are showing our own message.
            Utils.showSnackbarLong(str("morphe_sb_settings_import_failed", ex.getMessage()));
            return;
        }

        List<String> errors = new ArrayList<>();

        importValue(errors, "barTypes", () -> {
            JSONObject barTypesObject = settingsJson.getJSONObject("barTypes");
            for (SegmentCategory category : SegmentCategory.categoriesWithoutUnsubmitted()) {
                if (!barTypesObject.has(category.keyValue)) continue;

                importValue(errors, "barTypes." + category.keyValue, () -> {
                    JSONObject categoryObject = barTypesObject.getJSONObject(category.keyValue);
                    // Older Morphe SB exports lack an opacity value.
                    if (categoryObject.has("color") && categoryObject.has("opacity")) {
                        String color = categoryObject.getString("color");
                        final double opacity = categoryObject.getDouble("opacity");
                        if (!(opacity >= 0 && opacity <= 1)) {
                            throw new IllegalArgumentException("invalid opacity: " + opacity);
                        }
                        category.setColorWithOpacity(color); // Throws if the color cannot be parsed.
                        category.setOpacity(opacity);
                    }
                });
            }
        });

        importValue(errors, "categorySelections", () -> {
            JSONArray categorySelectionsArray = settingsJson.getJSONArray("categorySelections");

            // Clear existing behavior, as browser plugin exports no behavior for ignored categories.
            for (SegmentCategory category : SegmentCategory.categoriesWithoutUnsubmitted()) {
                category.setBehaviour(CategoryBehaviour.IGNORE);
            }

            for (int i = 0, length = categorySelectionsArray.length(); i < length; i++) {
                final int index = i;
                importValue(errors, "categorySelections[" + index + "]", () -> {
                    JSONObject categorySelectionObject = categorySelectionsArray.getJSONObject(index);

                    String categoryKey = categorySelectionObject.getString("name");
                    SegmentCategory category = SegmentCategory.byCategoryKey(categoryKey);
                    if (category == null) {
                        return; // Unsupported category, ignore.
                    }

                    final int desktopValue = getInteger(categorySelectionObject, "option", Integer.MIN_VALUE);
                    CategoryBehaviour behaviour = CategoryBehaviour.byDesktopKeyValue(desktopValue);
                    if (behaviour == null) {
                        throw new IllegalArgumentException(categoryKey + " unknown behavior key: " + desktopValue);
                    }
                    if (category == SegmentCategory.HIGHLIGHT && behaviour == CategoryBehaviour.SKIP_AUTOMATICALLY_ONCE) {
                        errors.add("Skip-once behavior not allowed for " + categoryKey);
                        behaviour = CategoryBehaviour.SKIP_AUTOMATICALLY; // Use the closest match.
                    }
                    category.setBehaviour(behaviour);
                });
            }
        });
        SegmentCategory.updateEnabledCategories();

        if (settingsJson.has("userID")) {
            // User id does not exist if user never voted or created any segments.
            importValue(errors, "userID", () -> {
                String userID = settingsJson.getString("userID");
                if (!SponsorBlockHelpers.isValidSBUserID(userID)) {
                    throw new IllegalArgumentException("invalid userID");
                }
                Settings.SB_PRIVATE_USER_ID.save(userID);
            });
        }

        importValue(errors, "isVip", () ->
                Settings.SB_USER_IS_VIP.save(settingsJson.getBoolean("isVip")));
        importValue(errors, "dontShowNotice", () ->
                Settings.SB_TOAST_ON_SKIP.save(!settingsJson.getBoolean("dontShowNotice")));
        importValue(errors, "trackViewCount", () ->
                Settings.SB_TRACK_SKIP_COUNT.save(settingsJson.getBoolean("trackViewCount")));
        importValue(errors, "showTimeWithSkips", () ->
                Settings.SB_VIDEO_LENGTH_WITHOUT_SEGMENTS.save(settingsJson.getBoolean("showTimeWithSkips")));

        importValue(errors, "serverAddress", () -> {
            String serverAddress = settingsJson.getString("serverAddress");
            if (!SponsorBlockHelpers.isValidSBServerAddress(serverAddress)) {
                throw new IllegalArgumentException("invalid serverAddress: " + serverAddress);
            }
            Settings.SB_API_URL.save(serverAddress);
        });

        importValue(errors, "minDuration", () -> {
            final float minDuration = (float) settingsJson.getDouble("minDuration");
            if (minDuration < 0 || !Float.isFinite(minDuration)) {
                throw new IllegalArgumentException("invalid minDuration: " + minDuration);
            }
            Settings.SB_SEGMENT_MIN_DURATION.save(minDuration);
        });

        if (settingsJson.has("skipCount")) {
            importValue(errors, "skipCount", () ->
                    Settings.SB_LOCAL_TIME_SAVED_NUMBER_SEGMENTS.save(getInteger(settingsJson, "skipCount", 0)));
        }

        if (settingsJson.has("minutesSaved")) {
            importValue(errors, "minutesSaved", () -> {
                final double minutesSaved = settingsJson.getDouble("minutesSaved");
                if (minutesSaved < 0 || !Double.isFinite(minutesSaved)
                        || minutesSaved > Long.MAX_VALUE / 60000.0) {
                    throw new IllegalArgumentException("invalid minutesSaved: " + minutesSaved);
                }
                Settings.SB_LOCAL_TIME_SAVED_MILLISECONDS.save((long) (minutesSaved * 60 * 1000));
            });
        }

        if (errors.isEmpty()) {
            Utils.showSnackbarLong(str("morphe_sb_settings_import_successful"));
        } else {
            Utils.showSnackbarLong(str("morphe_sb_settings_import_partial", String.join("\n", errors)));
        }
    }

    public static String exportDesktopSettings() {
        Utils.verifyOnMainThread();
        try {
            Logger.printDebug(() -> "Creating SponsorBlock export settings string");
            JSONObject json = new JSONObject();

            JSONObject barTypesObject = new JSONObject(); // Categories' colors.
            JSONArray categorySelectionsArray = new JSONArray(); // Categories' behavior.

            SegmentCategory[] categories = SegmentCategory.categoriesWithoutUnsubmitted();
            for (SegmentCategory category : categories) {
                JSONObject categoryObject = new JSONObject();
                String categoryKey = category.keyValue;
                // SB settings use separate color and opacity.
                categoryObject.put("color", category.getColorStringWithoutOpacity());
                categoryObject.put("opacity", category.getOpacity());
                barTypesObject.put(categoryKey, categoryObject);

                if (category.behaviour != CategoryBehaviour.IGNORE) {
                    JSONObject behaviorObject = new JSONObject();
                    behaviorObject.put("name", categoryKey);
                    behaviorObject.put("option", category.behaviour.desktopKeyValue);
                    categorySelectionsArray.put(behaviorObject);
                }
            }
            if (SponsorBlockHelpers.userHasSBPrivateID()) {
                json.put("userID", Settings.SB_PRIVATE_USER_ID.get());
            }
            json.put("isVip", Settings.SB_USER_IS_VIP.get());
            json.put("serverAddress", Settings.SB_API_URL.get());
            json.put("dontShowNotice", !Settings.SB_TOAST_ON_SKIP.get());
            json.put("showTimeWithSkips", Settings.SB_VIDEO_LENGTH_WITHOUT_SEGMENTS.get());
            json.put("minDuration", Settings.SB_SEGMENT_MIN_DURATION.get());
            json.put("trackViewCount", Settings.SB_TRACK_SKIP_COUNT.get());
            json.put("skipCount", Settings.SB_LOCAL_TIME_SAVED_NUMBER_SEGMENTS.get());
            json.put("minutesSaved", Settings.SB_LOCAL_TIME_SAVED_MILLISECONDS.get() / (60f * 1000));

            json.put("categorySelections", categorySelectionsArray);
            json.put("barTypes", barTypesObject);

            return json.toString(2);
        } catch (Exception ex) {
            Logger.printInfo(() -> "failed to export settings", ex); // Use info level, as we are showing our own message.
            Utils.showSnackbarLong(str("morphe_sb_settings_export_failed", ex));
            return "";
        }
    }

    /**
     * Warns that the export contains the private user ID, unless the user dismissed the warning.
     */
    private static void showExportWarningIfNeeded(@Nullable Activity activity) {
        Utils.verifyOnMainThread();

        // If user has a SponsorBlock user ID then show a warning.
        if (activity != null && SponsorBlockHelpers.userHasSBPrivateID()
                && !Settings.SB_HIDE_EXPORT_WARNING.get()) {
            // Create the custom dialog.
            CustomDialog customDialog = new CustomDialog.Builder(activity)
                    .setMessage(str("morphe_sb_settings_morphe_export_user_id_warning"))
                    .setOkButton()
                    .setNeutralButton(str("morphe_do_not_show_again"), () -> Settings.SB_HIDE_EXPORT_WARNING.save(true))
                    .build();

            customDialog.getDialog().setCancelable(false);
            customDialog.show();
        }
    }
}
