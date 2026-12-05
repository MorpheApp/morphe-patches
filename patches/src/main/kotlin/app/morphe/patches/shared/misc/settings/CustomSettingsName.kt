/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2691
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.shared.misc.settings

import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settingsmenu.PreferenceGroupFindPreferenceFingerprint
import app.morphe.patches.shared.misc.settingsmenu.PreferenceSetTitleFingerprint

private const val EXTENSION_CLASS = "Lapp/morphe/extension/shared/patches/SettingsNamePatch;"

/**
 * Key of the Morphe entry added to the app settings screen. The entry declares its name in XML,
 * so renaming it is only possible after it is inflated, by looking it up with this key.
 */
internal const val SETTINGS_NAME_PREFERENCE_KEY = "morphe_settings_root"

internal fun customSettingsNamePreference() = ListPreference(
    key = "morphe_settings_name",
    tag = "app.morphe.extension.shared.settings.preference.SettingsNamePreference"
)

/**
 * Renames the entry keyed [SETTINGS_NAME_PREFERENCE_KEY], and does nothing if the user
 * set no name of their own. The registers are names such as `t0` or `v5`, and must be free
 * at the insertion point.
 *
 * @param getPreferenceScreen Instructions that leave the root PreferenceScreen in [screenRegister].
 */
internal fun customSettingsNameInstructions(
    getPreferenceScreen: String,
    screenRegister: String,
    preferenceRegister: String,
    nameRegister: String
) = """
    invoke-static { }, $EXTENSION_CLASS->getCustomSettingsName()Ljava/lang/String;
    move-result-object $nameRegister
    if-eqz $nameRegister, :morphe_settings_name_exit

    $getPreferenceScreen
    if-eqz $screenRegister, :morphe_settings_name_exit

    const-string $preferenceRegister, "$SETTINGS_NAME_PREFERENCE_KEY"
    invoke-virtual { $screenRegister, $preferenceRegister }, ${PreferenceGroupFindPreferenceFingerprint.method}
    move-result-object $preferenceRegister
    if-eqz $preferenceRegister, :morphe_settings_name_exit

    invoke-virtual { $preferenceRegister, $nameRegister }, ${PreferenceSetTitleFingerprint.method}

    :morphe_settings_name_exit
    nop
"""
