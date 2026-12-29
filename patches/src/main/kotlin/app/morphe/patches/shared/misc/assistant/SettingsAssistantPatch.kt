/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.shared.misc.assistant

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.PatchDefinition
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patches.shared.misc.settings.preference.BasePreferenceScreen
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory
import app.morphe.util.setExtensionIsPatchIncluded

/**
 * Its isPatchIncluded() tells the extension of each app that the settings search has AI search.
 */
private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/shared/patches/SettingsAssistantPatch;"

/**
 * Needed to use Gemini Nano.
 */
internal const val PERMISSION_AICORE = "com.google.android.apps.aicore.service.BIND_SERVICE"

private val PERMISSIONS = listOf(
    PERMISSION_AICORE,
    // The search model downloads by itself only on unmetered networks.
    "android.permission.ACCESS_NETWORK_STATE"
)

fun settingsAssistantManifestPatch() = patch {
    execute {
        resourceXml("AndroidManifest.xml").use { manifest ->
            PERMISSIONS.forEach { permission ->
                if (manifest.elements("uses-permission").none {
                        it.attribute("android:name") == permission
                    }
                ) {
                    manifest.root.appendChild("uses-permission") {
                        setAttribute("android:name", permission)
                    }
                }
            }
        }
    }
}

/**
 * Patch shared with YouTube, YT Music and Reddit.
 *
 * @param hostExtensionClass Extension class that connects the settings of the app to the assistant.
 * @param preferenceScreen Screen of the AI search setting, or null if the extension adds it.
 */
internal fun settingsAssistantPatch(
    block: PatchDefinition.() -> Unit,
    hostExtensionClass: String,
    mainActivityOnCreateFingerprint: Fingerprint,
    preferenceScreen: BasePreferenceScreen.PreferenceContainer? = null,
) = patch(
    name = "Settings assistant",
    description = "Adds AI search to the settings search: describe what you want to do, " +
            "and on-device Gemini Nano or a downloaded AI model finds the settings."
) {
    block()

    dependsOn(settingsAssistantManifestPatch())

    extendWith("extensions/assistant.mpe")

    execute {
        setExtensionIsPatchIncluded(EXTENSION_CLASS)

        preferenceScreen?.addPreferences(
            noTitleUnsortedPreferenceCategory(
                ListPreference(
                    key = "morphe_settings_ai_search_type",
                    tag = "app.morphe.extension.assistant.AiSearchTypePreference"
                )
            )
        )

        mainActivityOnCreateFingerprint.method.addInstruction(
            0,
            "invoke-static { p0 }, $hostExtensionClass->" +
                    "onMainActivityCreated(Landroid/app/Activity;)V"
        )
    }
}
