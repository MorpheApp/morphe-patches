/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.shared.misc.version

import app.morphe.patcher.patch.packageMetadata
import app.morphe.patcher.patch.patch
import kotlin.reflect.KProperty

/**
 * Checks the version of the app that is patched. The property that is delegated to this has the version
 * in its name, such as `val is_21_35_or_greater by versionCheck`, which is true with 21.35.000 and newer.
 */
internal class AppVersionCheck {

    /**
     * Not null once the version is known, so an exception is thrown if a property is used by a patch
     * that does not depend on [versionPatch].
     */
    private var appVersion: List<Int>? = null

    /**
     * Reads the version of the app. Patches that use a property must depend on this patch.
     */
    val versionPatch = patch {
        execute {
            setAppVersion(packageMetadata.versionName)
        }
    }

    internal fun setAppVersion(versionName: String) {
        appVersion = parseVersion(versionName)
    }

    operator fun getValue(thisRef: Any?, property: KProperty<*>): Boolean {
        val version = checkNotNull(appVersion) {
            "${property.name} is used before the version check patch is executed"
        }
        return isVersionOrGreater(version, minimumVersion(property.name))
    }
}

private val PROPERTY_NAME_REGEX = Regex("is_([0-9]+(?:_[0-9]+)*)_or_greater")

private val NUMBER_REGEX = Regex("[0-9]+")

internal fun parseVersion(versionName: String) = NUMBER_REGEX.findAll(versionName).map { it.value.toInt() }.toList()

internal fun minimumVersion(propertyName: String): List<Int> {
    val match = requireNotNull(PROPERTY_NAME_REGEX.matchEntire(propertyName)) {
        "Not the name of a version check: $propertyName"
    }
    return parseVersion(match.groupValues[1])
}

/**
 * Compares the numbers and not the text, as the text of 10.01 is less than the text of 9.51.
 * Numbers that are missing are zero.
 */
internal fun isVersionOrGreater(version: List<Int>, minimum: List<Int>): Boolean {
    for (index in 0 until maxOf(version.size, minimum.size)) {
        val number = version.getOrElse(index) { 0 }
        val minimumNumber = minimum.getOrElse(index) { 0 }
        if (number != minimumNumber) {
            return number > minimumNumber
        }
    }
    return true
}
