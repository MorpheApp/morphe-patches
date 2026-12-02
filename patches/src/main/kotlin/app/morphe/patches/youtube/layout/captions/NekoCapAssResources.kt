/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5741
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.patch.listApkEntries
import app.morphe.patcher.patch.resourceFile
import app.morphe.util.inputStreamFromBundledResource

private const val BUNDLE = "nekocap-ass"

internal fun copyNekoCapAssResources() {
    fun copy(source: String, destination: String): Boolean {
        val input = inputStreamFromBundledResource(BUNDLE, source) ?: return false
        val file = resourceFile(destination, copy = false)
        file.parentFile.mkdirs()
        input.use { from -> file.outputStream().use(from::copyTo) }
        return true
    }

    val libraries = listOf("libmorphe_nekocap_ass.so", "libfribidi.so")
    val abis = listApkEntries("lib/").mapNotNull { path ->
        path.split('/').takeIf { it.size == 3 && it[2].endsWith(".so") }?.get(1)
    }.toSet()
    var installed = false
    for (abi in abis.intersect(setOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64"))) {
        val prefix = "lib/$abi"
        if (!copy("$prefix/${libraries[0]}", "$prefix/${libraries[0]}")) continue
        check(copy("$prefix/${libraries[1]}", "$prefix/${libraries[1]}")) { "Incomplete NekoCap ASS ABI: $abi" }
        installed = true
    }
    if (!installed) return
    val assets = "assets/morphe/nekocap-ass"
    check(copy("playfair-display.ttf", "$assets/playfair-display.ttf"))
    for (notice in listOf("android-ndk.txt", "libass.txt", "fribidi.txt", "harfbuzz.txt", "freetype.txt",
        "playfair-display.txt", "sources.sha256")) {
        check(copy("licenses/$notice", "$assets/licenses/$notice")) { "Missing NekoCap ASS notice: $notice" }
    }
}
