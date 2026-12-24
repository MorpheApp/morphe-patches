/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.shared.misc.assistant

import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml

/**
 * Its isPatchIncluded() tells the extension of each app that the settings search has AI search.
 */
internal const val SETTINGS_ASSISTANT_EXTENSION_CLASS =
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
