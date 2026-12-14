package app.morphe.extension.shared.settings;

import static java.lang.Boolean.FALSE;
import static java.lang.Boolean.TRUE;
import static app.morphe.extension.shared.StringRef.sf;
import static app.morphe.extension.shared.settings.Setting.parentNot;

import app.morphe.extension.shared.patches.PatchesUpdateNoticePatch.UpdateNoticeType;
import app.morphe.extension.shared.settings.lock.SettingsLockMode.LockScope;
import app.morphe.extension.shared.settings.lock.SettingsLockMode.UnlockMethod;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.settings.preference.SeekBarPreference.SeekBarConfig;
import app.morphe.extension.shared.settings.search.AiSearchAvailability;
import app.morphe.extension.shared.settings.search.AiSearchType;

public class SharedSettings extends BaseSettings {
    public static final IntegerSetting CHECK_ENVIRONMENT_WARNINGS_ISSUED = new IntegerSetting("morphe_check_environment_warnings_issued", 0, true, false);

    /** Use the icons declared in the preferences created during patching. If no icons or styles are declared then this setting does nothing. */
    public static final BooleanSetting SHOW_MENU_ICONS = new BooleanSetting("morphe_show_menu_icons", TRUE, true);

    /** Name shown for the Morphe settings: a preset entry value, or a name the user typed. */
    public static final StringSetting SETTINGS_NAME = new StringSetting("morphe_settings_name", "DEFAULT", true);

    public static final BooleanSetting SETTINGS_SEARCH_HISTORY = new BooleanSetting("morphe_settings_search_history", TRUE, true);
    /** The main settings screen shows a search bar with Language and About buttons, instead of the settings name and a search button. */
    public static final BooleanSetting SETTINGS_SEARCH_BAR = new BooleanSetting("morphe_settings_search_bar", TRUE, true);
    public static final StringSetting SETTINGS_SEARCH_ENTRIES = new StringSetting("morphe_settings_search_entries", "");
    /** What settings search uses to also find settings by meaning. Used by the Settings assistant patch. */
    public static final EnumSetting<AiSearchType> SETTINGS_AI_SEARCH_TYPE = new EnumSetting<>("morphe_settings_ai_search_type", AiSearchType.DEFAULT, new AiSearchAvailability());
    /** If the user closed the AI search guide under the search bar. Not in the UI, but exported so it stays hidden after an import. */
    public static final BooleanSetting SETTINGS_AI_SEARCH_GUIDE_DISMISSED = new BooleanSetting("morphe_settings_ai_search_guide_dismissed", FALSE);

    /** Days a dot is shown next to new settings. Used by YouTube, YouTube Music and Reddit. */
    public static final IntegerSetting SETTINGS_NEW_INDICATOR_DAYS = new IntegerSetting("morphe_settings_new_indicator_days", 2);

    public static final StringSetting EXPERIMENTAL_APP_CONFIRMED = new StringSetting("morphe_experimental_app_target_confirmed", "", false, false);

    public static final EnumSetting<UpdateNoticeType> PATCHES_UPDATE_NOTICE = new EnumSetting<>("morphe_patches_update_notice", UpdateNoticeType.OFF);
    public static final StringSetting PATCHES_UPDATE_NOTICE_DISMISSED_VERSION = new StringSetting("morphe_patches_update_notice_dismissed_version", "", false, false);

    /** If the GmsCore battery optimization dialogs should be shown. */
    public static final BooleanSetting GMS_CORE_BATTERY_OPTIMIZATION_DIALOG = new BooleanSetting("morphe_gms_core_battery_optimization_dialog", TRUE, true, "morphe_gms_core_battery_optimization_dialog_user_dialog_message");

    /** Used by YouTube, YouTube Music and Reddit. */
    public static final BooleanSetting OPEN_SYSTEM_SHARE_SHEET = new BooleanSetting("morphe_open_system_share_sheet", FALSE);

    // Settings lock / parental control. Used by YouTube, YouTube Music and Reddit.
    public static final EnumSetting<LockScope> SETTINGS_LOCK_SCOPE = new EnumSetting<>("morphe_settings_lock_scope", LockScope.OFF);
    public static final EnumSetting<UnlockMethod> SETTINGS_LOCK_METHOD = new EnumSetting<>("morphe_settings_lock_method", UnlockMethod.PIN);
    public static final StringSetting SETTINGS_LOCK_PIN_HASH = new StringSetting("morphe_settings_lock_pin_hash", "", false, false);
    public static final IntegerSetting SETTINGS_LOCK_DELAY_SECONDS = new IntegerSetting("morphe_settings_lock_delay_seconds", 30, false, parentNot(SETTINGS_LOCK_METHOD, UnlockMethod.PIN));
    public static final StringSetting SETTINGS_LOCK_KEYS = new StringSetting("morphe_settings_lock_keys", "");
    public static final StringSetting SETTINGS_LOCK_PENDING_UNLOCKS = new StringSetting("morphe_settings_lock_pending_unlocks", "", false, false);

    // Feature flags manager. Used by YouTube, YouTube Music and Reddit.
    public static final StringSetting DISABLED_FEATURE_FLAGS = new StringSetting("morphe_disabled_feature_flags", "", true, parentNot(DEBUG_LEVEL, DebugLevel.DISABLED));
    public static final StringSetting FORCED_FEATURE_FLAGS = new StringSetting("morphe_forced_feature_flags", "", true, parentNot(DEBUG_LEVEL, DebugLevel.DISABLED));
    public static final StringSetting FEATURE_FLAGS_BISECT = new StringSetting("morphe_feature_flags_bisect", "", false, false, null, parentNot(DEBUG_LEVEL, DebugLevel.DISABLED));

    static {
        SeekBarPreference.register(new SeekBarConfig(SETTINGS_NEW_INDICATOR_DAYS,
                0, 14, 1, "", 1, sf("morphe_settings_new_indicator_days_off"), null));
    }

}
