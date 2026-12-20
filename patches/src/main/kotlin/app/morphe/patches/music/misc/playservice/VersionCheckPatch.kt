@file:Suppress("ktlint:standard:property-naming")

package app.morphe.patches.music.misc.playservice

import app.morphe.patcher.patch.packageMetadata
import app.morphe.patcher.patch.patch
import kotlin.properties.Delegates

// Use notNull delegate so an exception is thrown if these fields are accessed before they are set.

var is_9_19_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_20_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_21_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_24_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_26_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_28_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_30_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_32_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_33_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_34_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_35_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_37_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_38_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_39_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_40_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_41_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_43_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_44_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_45_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_46_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_49_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_50_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_51_or_greater: Boolean by Delegates.notNull()
    private set

val versionCheckPatch = patch {
    execute {
        val versionName = packageMetadata.versionName
        fun isEqualsOrGreaterThan(version: String): Boolean {
            return versionName >= version
        }

        is_9_19_or_greater = isEqualsOrGreaterThan("9.19.00")
        is_9_20_or_greater = isEqualsOrGreaterThan("9.20.00")
        is_9_21_or_greater = isEqualsOrGreaterThan("9.21.00")
        is_9_24_or_greater = isEqualsOrGreaterThan("9.24.00")
        is_9_26_or_greater = isEqualsOrGreaterThan("9.26.00")
        is_9_28_or_greater = isEqualsOrGreaterThan("9.28.00")
        is_9_30_or_greater = isEqualsOrGreaterThan("9.30.00")
        is_9_32_or_greater = isEqualsOrGreaterThan("9.32.00")
        is_9_33_or_greater = isEqualsOrGreaterThan("9.33.00")
        is_9_34_or_greater = isEqualsOrGreaterThan("9.34.00")
        is_9_35_or_greater = isEqualsOrGreaterThan("9.35.00")
        is_9_37_or_greater = isEqualsOrGreaterThan("9.37.00")
        is_9_38_or_greater = isEqualsOrGreaterThan("9.38.00")
        is_9_39_or_greater = isEqualsOrGreaterThan("9.39.00")
        is_9_40_or_greater = isEqualsOrGreaterThan("9.40.00")
        is_9_41_or_greater = isEqualsOrGreaterThan("9.41.00")
        is_9_43_or_greater = isEqualsOrGreaterThan("9.43.00")
        is_9_44_or_greater = isEqualsOrGreaterThan("9.44.00")
        is_9_45_or_greater = isEqualsOrGreaterThan("9.45.00")
        is_9_46_or_greater = isEqualsOrGreaterThan("9.46.00")
        is_9_49_or_greater = isEqualsOrGreaterThan("9.49.00")
        is_9_50_or_greater = isEqualsOrGreaterThan("9.50.00")
        is_9_51_or_greater = isEqualsOrGreaterThan("9.51.00")
    }
}
