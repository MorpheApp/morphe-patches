/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.patch.listApkEntries
import app.morphe.patcher.patch.resourceFile
import app.morphe.patches.all.misc.clone.setOrGetFallbackPackageName
import app.morphe.patches.youtube.misc.gms.Constants.YOUTUBE_PACKAGE_NAME
import app.morphe.util.inputStreamFromBundledResource

private const val BUNDLE = "nekocap-ass"

internal fun copyNekoCapAssResources() {
    // Mount installs keep the stock package. Their APK does not supply new native libraries.
    if (setOrGetFallbackPackageName(YOUTUBE_PACKAGE_NAME) == YOUTUBE_PACKAGE_NAME) return

    val abis = listApkEntries("lib/").mapNotNull { path ->
        path.split('/').takeIf { it.size == 3 && it[2].endsWith(".so") }?.get(1)
    }.toSet().intersect(setOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64"))

    fun exists(path: String) = inputStreamFromBundledResource(BUNDLE, path)?.use { true } ?: false

    val libraries = listOf("libcaption_ass_bridge.so", "libass.so")
    val nativeFiles = abis.map { abi -> libraries.map { "lib/$abi/$it" } }
        .filter { files -> files.all(::exists) }.flatten().associateWith { it }
    if (nativeFiles.isEmpty()) return
    val manifestPath = "licenses/manifest.txt"
    val manifest = inputStreamFromBundledResource(BUNDLE, manifestPath)?.bufferedReader()?.use { it.readLines() }
        ?: error("ASS bridge license manifest missing")
    require(manifest.all { it.startsWith("licenses/") && !it.contains("..") })
    val assets = (manifest + manifestPath).associateWith { "assets/morphe/nekocap-ass/$it" }
    require(assets.keys.all(::exists)) { "ASS bridge licenses missing" }

    (nativeFiles + assets).forEach { (source, destination) ->
        val file = resourceFile(destination, copy = false)
        file.parentFile.mkdirs()
        checkNotNull(inputStreamFromBundledResource(BUNDLE, source)).use { from ->
            file.outputStream().use(from::copyTo)
        }
    }
}
