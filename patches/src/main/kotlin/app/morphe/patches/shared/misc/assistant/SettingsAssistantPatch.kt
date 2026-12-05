/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.shared.misc.assistant

import app.morphe.patcher.patch.Option
import app.morphe.patcher.patch.booleanOption
import app.morphe.patcher.patch.listApkEntries
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceFile
import app.morphe.patcher.patch.resourceXml
import app.morphe.util.inputStreamFromBundledResource

private const val PERMISSION_AICORE_BIND_SERVICE =
    "com.google.android.apps.aicore.service.BIND_SERVICE"

// LiteRT-LM native libraries, unpacked into the patches bundle by the build.
private const val NATIVE_BUNDLE = "settings-assistant"
private const val NATIVE_ABI = "arm64-v8a"
private val NATIVE_LIBRARIES = listOf(
    "liblitertlm_jni.so",
    "libLiteRt.so",
)

fun settingsAssistantDownloadableModelsOption() = booleanOption(
    key = "downloadableModels",
    default = true,
    title = "Downloadable AI search",
    description = "Lets phones without Gemini Nano download an AI search model for the " +
            "assistant. Adds about 17 MB to the installed app.",
)

fun settingsAssistantManifestPatch(downloadableModelsOption: Option<Boolean>) = patch {
    execute {
        if (downloadableModelsOption.value == true) {
            copySettingsAssistantNativeLibraries()
        }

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

/**
 * Adds the LiteRT-LM native libraries if the app has arm64-v8a native libraries.
 * Only that ABI is bundled, so phones of other ABIs keep using Gemini Nano or search.
 */
private fun copySettingsAssistantNativeLibraries() {
    if (listApkEntries("lib/$NATIVE_ABI/").isEmpty()) return

    NATIVE_LIBRARIES.forEach { library ->
        val path = "lib/$NATIVE_ABI/$library"
        val file = resourceFile(path, copy = false)
        file.parentFile.mkdirs()
        checkNotNull(inputStreamFromBundledResource(NATIVE_BUNDLE, path)) {
            "Missing $NATIVE_BUNDLE/$path"
        }.use { input ->
            file.outputStream().use(input::copyTo)
        }
    }
}
