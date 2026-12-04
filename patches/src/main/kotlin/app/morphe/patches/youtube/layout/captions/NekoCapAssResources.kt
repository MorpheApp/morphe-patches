/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5860
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.patch.listApkEntries
import app.morphe.patcher.patch.resourceFile
import app.morphe.patches.all.misc.clone.setOrGetFallbackPackageName
import app.morphe.patches.youtube.misc.gms.Constants.YOUTUBE_PACKAGE_NAME
import app.morphe.util.inputStreamFromBundledResource

// libass-jni native libraries, unpacked into the patches bundle by the build.
private const val BUNDLE = "nekocap-ass"
private val SUPPORTED_ABIS = setOf("arm64-v8a", "armeabi-v7a", "x86_64")
private val LIBRARIES = listOf("libass.so", "libcaption_ass_bridge.so")

/**
 * Adds the libass-jni native libraries for each ABI the app already has native libraries for.
 *
 * @return If the libraries were added.
 */
internal fun copyNekoCapAssResources(): Boolean {
    // Mount installs keep the stock package. Their APK does not supply new native libraries.
    if (setOrGetFallbackPackageName(YOUTUBE_PACKAGE_NAME) == YOUTUBE_PACKAGE_NAME) return false

    val abis = listApkEntries("lib/").mapNotNullTo(mutableSetOf()) { path ->
        path.split('/').getOrNull(1)
    } intersect SUPPORTED_ABIS

    abis.forEach { abi ->
        LIBRARIES.forEach { library ->
            val path = "lib/$abi/$library"
            val file = resourceFile(path, copy = false)
            file.parentFile.mkdirs()
            checkNotNull(inputStreamFromBundledResource(BUNDLE, path)) { "Missing $BUNDLE/$path" }.use { input ->
                file.outputStream().use(input::copyTo)
            }
        }
    }

    return abis.isNotEmpty()
}
