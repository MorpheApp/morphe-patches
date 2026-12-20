@file:Suppress("ktlint:standard:property-naming")

package app.morphe.patches.reddit.misc.version

import app.morphe.patcher.patch.packageMetadata
import app.morphe.patcher.patch.patch
import kotlin.properties.Delegates

// Use notNull delegate so an exception is thrown if these fields are accessed before they are set.

var is_2024_03_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_04_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_11_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_14_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_16_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_18_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_20_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_21_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_24_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_25_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_26_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_30_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_32_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_33_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_36_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_37_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_38_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_39_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_40_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_41_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_42_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_43_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_44_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_45_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_46_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_47_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_48_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_49_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_50_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_51_0_or_greater: Boolean by Delegates.notNull()
    private set

val versionCheckPatch = patch {
    execute {
        val versionName = packageMetadata.versionName
        fun isEqualsOrGreaterThan(version: String): Boolean {
            return versionName >= version
        }

        is_2024_03_0_or_greater = isEqualsOrGreaterThan("2024.03.0")
        is_2026_04_0_or_greater = isEqualsOrGreaterThan("2026.04.0")
        is_2026_11_0_or_greater = isEqualsOrGreaterThan("2026.11.0")
        is_2026_14_0_or_greater = isEqualsOrGreaterThan("2026.14.0")
        is_2026_16_0_or_greater = isEqualsOrGreaterThan("2026.16.0")
        is_2026_18_0_or_greater = isEqualsOrGreaterThan("2026.18.0")
        is_2026_20_0_or_greater = isEqualsOrGreaterThan("2026.20.0")
        is_2026_21_0_or_greater = isEqualsOrGreaterThan("2026.21.0")
        is_2026_24_0_or_greater = isEqualsOrGreaterThan("2026.24.0")
        is_2026_25_0_or_greater = isEqualsOrGreaterThan("2026.25.0")
        is_2026_26_0_or_greater = isEqualsOrGreaterThan("2026.26.0")
        is_2026_30_0_or_greater = isEqualsOrGreaterThan("2026.30.0")
        is_2026_32_0_or_greater = isEqualsOrGreaterThan("2026.32.0")
        is_2026_33_0_or_greater = isEqualsOrGreaterThan("2026.33.0")
        is_2026_36_0_or_greater = isEqualsOrGreaterThan("2026.36.0")
        is_2026_37_0_or_greater = isEqualsOrGreaterThan("2026.37.0")
        is_2026_38_0_or_greater = isEqualsOrGreaterThan("2026.38.0")
        is_2026_39_0_or_greater = isEqualsOrGreaterThan("2026.39.0")
        is_2026_40_0_or_greater = isEqualsOrGreaterThan("2026.40.0")
        is_2026_41_0_or_greater = isEqualsOrGreaterThan("2026.41.0")
        is_2026_42_0_or_greater = isEqualsOrGreaterThan("2026.42.0")
        is_2026_43_0_or_greater = isEqualsOrGreaterThan("2026.43.0")
        is_2026_44_0_or_greater = isEqualsOrGreaterThan("2026.44.0")
        is_2026_45_0_or_greater = isEqualsOrGreaterThan("2026.45.0")
        is_2026_46_0_or_greater = isEqualsOrGreaterThan("2026.46.0")
        is_2026_47_0_or_greater = isEqualsOrGreaterThan("2026.47.0")
        is_2026_48_0_or_greater = isEqualsOrGreaterThan("2026.48.0")
        is_2026_49_0_or_greater = isEqualsOrGreaterThan("2026.49.0")
        is_2026_50_0_or_greater = isEqualsOrGreaterThan("2026.50.0")
        is_2026_51_0_or_greater = isEqualsOrGreaterThan("2026.51.0")
    }
}
