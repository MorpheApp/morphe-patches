/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.shared.misc.assistant

import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml

private const val PERMISSION_AICORE_BIND_SERVICE =
    "com.google.android.apps.aicore.service.BIND_SERVICE"

fun settingsAssistantManifestPatch() = patch {
    execute {
        resourceXml("AndroidManifest.xml").use { manifest ->
            if (manifest.elements("uses-permission").none {
                    it.attribute("android:name") == PERMISSION_AICORE_BIND_SERVICE
                }
            ) {
                manifest.root.appendChild("uses-permission") {
                    setAttribute("android:name", PERMISSION_AICORE_BIND_SERVICE)
                }
            }
        }
    }
}
