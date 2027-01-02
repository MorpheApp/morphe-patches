/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.shared

import app.morphe.patcher.patch.resourceXml

/**
 * Adds a provider that shares files of the extension with other apps.
 * Call from a finalize block, so the authority uses the package name of the patched app.
 *
 * @param className Extension class name of the provider.
 * @param authoritySuffix Added after the package name.
 */
internal fun addFileProvider(className: String, authoritySuffix: String) {
    resourceXml("AndroidManifest.xml").use { manifest ->
        val packageName = manifest.root.attribute("package")
            ?: "com.google.android.apps.youtube.music"
        val authority = "$packageName.$authoritySuffix"
        val application = manifest.elements("application").first()
        val existing = application.elements("provider").firstOrNull {
            it.attribute("android:name") == className
        }
        if (existing != null) {
            existing.setAttribute("android:authorities", authority)
        } else {
            application.appendChild("provider") {
                setAttribute("android:name", className)
                setAttribute("android:authorities", authority)
                setAttribute("android:exported", "false")
                setAttribute("android:grantUriPermissions", "true")
            }
        }
    }
}
