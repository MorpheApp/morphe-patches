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
import android.graphics.Color;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.EnumMap;
import java.util.Map;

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

    public static void importDesktopSettings(String json) {
        Utils.verifyOnMainThread();
        try {
            JSONObject settingsJson = new JSONObject(json);
            JSONObject barTypesObject = settingsJson.getJSONObject("barTypes");
            JSONArray categorySelectionsArray = settingsJson.getJSONArray("categorySelections");

            // Read and validate everything before applying anything, so a malformed
            // import cannot leave half of the settings overwritten.
            SegmentCategory[] categories = SegmentCategory.categoriesWithoutUnsubmitted();
            Map<SegmentCategory, String> colors = new EnumMap<>(SegmentCategory.class);
            Map<SegmentCategory, Double> opacities = new EnumMap<>(SegmentCategory.class);
            for (SegmentCategory category : categories) {
                if (barTypesObject.has(category.keyValue)) {
                    JSONObject categoryObject = barTypesObject.getJSONObject(category.keyValue);
                    // Older Morphe SB exports lack an opacity value.
                    if (categoryObject.has("color") && categoryObject.has("opacity")) {
                        String color = categoryObject.getString("color");
                        Color.parseColor(color); // Throws if the color cannot be parsed.
                        double opacity = categoryObject.getDouble("opacity");
                        if (!(opacity >= 0 && opacity <= 1)) {
                            throw new IllegalArgumentException("invalid opacity: " + opacity);
                        }
                        colors.put(category, color);
                        opacities.put(category, opacity);
                    }
                }
            }

            for (int i = 0, length = categorySelectionsArray.length(); i < length; i++) {
                JSONObject categorySelectionObject = categorySelectionsArray.getJSONObject(i);
                // Unknown categories are skipped when applying, so their option is not read either.
                if (SegmentCategory.byCategoryKey(categorySelectionObject.getString("name")) != null) {
                    // getInt would silently narrow NaN to 0 and huge values to Integer.MAX_VALUE.
                    double option = categorySelectionObject.getDouble("option");
                    if (!Double.isFinite(option) || option != Math.floor(option)
                            || option < Integer.MIN_VALUE || option > Integer.MAX_VALUE) {
                        throw new IllegalArgumentException("invalid option: " + option);
                    }
                }
            }

            @Nullable String userID = settingsJson.has("userID") ? settingsJson.getString("userID") : null;
            final boolean isVip = settingsJson.getBoolean("isVip");
            final boolean dontShowNotice = settingsJson.getBoolean("dontShowNotice");
            final boolean trackViewCount = settingsJson.getBoolean("trackViewCount");
            final boolean showTimeWithSkips = settingsJson.getBoolean("showTimeWithSkips");
            final String serverAddress = settingsJson.getString("serverAddress");

            final float minDuration = (float) settingsJson.getDouble("minDuration");
            if (minDuration < 0 || !Float.isFinite(minDuration)) {
                throw new IllegalArgumentException("invalid minDuration: " + minDuration);
            }

            @Nullable Integer skipCount = null;
            if (settingsJson.has("skipCount")) {
                // getInt would silently narrow NaN to 0 and huge values to Integer.MAX_VALUE.
                double skipCountValue = settingsJson.getDouble("skipCount");
                if (!Double.isFinite(skipCountValue) || skipCountValue != Math.floor(skipCountValue)
                        || skipCountValue < 0 || skipCountValue > Integer.MAX_VALUE) {
                    throw new IllegalArgumentException("invalid skipCount: " + skipCountValue);
                }
                skipCount = (int) skipCountValue;
            }

            @Nullable Double minutesSaved = null;
            if (settingsJson.has("minutesSaved")) {
                minutesSaved = settingsJson.getDouble("minutesSaved");
                if (minutesSaved < 0 || !Double.isFinite(minutesSaved)
                        || minutesSaved > Long.MAX_VALUE / 60000.0) {
                    throw new IllegalArgumentException("invalid minutesSaved: " + minutesSaved);
                }
            }

            for (SegmentCategory category : categories) {
                // Clear existing behavior, as browser plugin exports no behavior for ignored categories.
                category.setBehaviour(CategoryBehaviour.IGNORE);
                String color = colors.get(category);
                if (color != null) {
                    category.setColorWithOpacity(color);
                    category.setOpacity(opacities.get(category));
                }
            }

            for (int i = 0, length = categorySelectionsArray.length(); i < length; i++) {
                JSONObject categorySelectionObject = categorySelectionsArray.getJSONObject(i);

                String categoryKey = categorySelectionObject.getString("name");
                SegmentCategory category = SegmentCategory.byCategoryKey(categoryKey);
                if (category == null) {
                    continue; // Unsupported category, ignore.
                }

                final int desktopValue = categorySelectionObject.getInt("option");
                CategoryBehaviour behaviour = CategoryBehaviour.byDesktopKeyValue(desktopValue);
                if (behaviour == null) {
                    Utils.showSnackbarLong(categoryKey + " unknown behavior key: " + desktopValue);
                } else if (category == SegmentCategory.HIGHLIGHT && behaviour == CategoryBehaviour.SKIP_AUTOMATICALLY_ONCE) {
                    Utils.showSnackbarLong("Skip-once behavior not allowed for " + category.keyValue);
                    category.setBehaviour(CategoryBehaviour.SKIP_AUTOMATICALLY); // Use the closest match.
                } else {
                    category.setBehaviour(behaviour);
                }
            }
            SegmentCategory.updateEnabledCategories();

            // User id does not exist if user never voted or created any segments.
            if (userID != null && SponsorBlockHelpers.isValidSBUserID(userID)) {
                Settings.SB_PRIVATE_USER_ID.save(userID);
            }
            Settings.SB_USER_IS_VIP.save(isVip);
            Settings.SB_TOAST_ON_SKIP.save(!dontShowNotice);
            Settings.SB_TRACK_SKIP_COUNT.save(trackViewCount);
            Settings.SB_VIDEO_LENGTH_WITHOUT_SEGMENTS.save(showTimeWithSkips);

            if (SponsorBlockHelpers.isValidSBServerAddress(serverAddress)) {
                Settings.SB_API_URL.save(serverAddress);
            }

            Settings.SB_SEGMENT_MIN_DURATION.save(minDuration);

            if (skipCount != null) {
                Settings.SB_LOCAL_TIME_SAVED_NUMBER_SEGMENTS.save(skipCount);
            }

            if (minutesSaved != null) {
                Settings.SB_LOCAL_TIME_SAVED_MILLISECONDS.save((long) (minutesSaved * 60 * 1000));
            }

            Utils.showSnackbarLong(str("morphe_sb_settings_import_successful"));
        } catch (Exception ex) {
            Logger.printInfo(() -> "failed to import settings", ex); // Use info level, as we are showing our own message.
            Utils.showSnackbarLong(str("morphe_sb_settings_import_failed", ex.getMessage()));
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

            Utils.showDialog(activity, customDialog.getDialog(), false, null);
        }
    }
}
