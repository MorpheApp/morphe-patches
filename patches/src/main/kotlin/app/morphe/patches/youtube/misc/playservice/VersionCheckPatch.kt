@file:Suppress("ktlint:standard:property-naming")

package app.morphe.patches.youtube.misc.playservice

import app.morphe.patcher.patch.packageMetadata
import app.morphe.patcher.patch.patch
import kotlin.properties.Delegates

// Use notNull delegate so an exception is thrown if these fields are accessed before they are set.

var is_20_27_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_28_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_29_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_30_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_31_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_34_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_35_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_37_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_38_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_39_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_40_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_41_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_43_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_45_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_46_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_47_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_49_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_51_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_02_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_03_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_04_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_05_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_06_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_07_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_08_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_10_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_11_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_12_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_13_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_14_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_15_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_16_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_17_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_18_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_19_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_20_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_21_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_23_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_24_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_25_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_26_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_28_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_29_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_30_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_31_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_32_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_33_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_34_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_35_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_36_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_38_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_39_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_40_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_41_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_42_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_43_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_44_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_45_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_46_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_47_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_49_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_50_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_51_or_greater : Boolean by Delegates.notNull()
    private set

val versionCheckPatch = patch {
    execute {
        val versionName = packageMetadata.versionName
        fun isEqualsOrGreaterThan(version: String): Boolean {
            return versionName >= version
        }

        is_20_27_or_greater = isEqualsOrGreaterThan("20.27.00")
        is_20_28_or_greater = isEqualsOrGreaterThan("20.28.00")
        is_20_29_or_greater = isEqualsOrGreaterThan("20.29.00")
        is_20_30_or_greater = isEqualsOrGreaterThan("20.30.00")
        is_20_31_or_greater = isEqualsOrGreaterThan("20.31.00")
        is_20_34_or_greater = isEqualsOrGreaterThan("20.34.00")
        is_20_35_or_greater = isEqualsOrGreaterThan("20.35.00")
        is_20_37_or_greater = isEqualsOrGreaterThan("20.37.00")
        is_20_38_or_greater = isEqualsOrGreaterThan("20.38.00")
        is_20_39_or_greater = isEqualsOrGreaterThan("20.39.00")
        is_20_40_or_greater = isEqualsOrGreaterThan("20.40.00")
        is_20_41_or_greater = isEqualsOrGreaterThan("20.41.00")
        is_20_43_or_greater = isEqualsOrGreaterThan("20.43.00")
        is_20_45_or_greater = isEqualsOrGreaterThan("20.45.00")
        is_20_46_or_greater = isEqualsOrGreaterThan("20.46.00")
        is_20_47_or_greater = isEqualsOrGreaterThan("20.47.00")
        is_20_49_or_greater = isEqualsOrGreaterThan("20.49.00")
        is_20_51_or_greater = isEqualsOrGreaterThan("20.51.00")
        is_21_02_or_greater = isEqualsOrGreaterThan("21.02.00")
        is_21_03_or_greater = isEqualsOrGreaterThan("21.03.000")
        is_21_04_or_greater = isEqualsOrGreaterThan("21.04.000")
        is_21_05_or_greater = isEqualsOrGreaterThan("21.05.000")
        is_21_06_or_greater = isEqualsOrGreaterThan("21.06.000")
        is_21_07_or_greater = isEqualsOrGreaterThan("21.07.000")
        is_21_08_or_greater = isEqualsOrGreaterThan("21.08.000")
        is_21_10_or_greater = isEqualsOrGreaterThan("21.10.000")
        is_21_11_or_greater = isEqualsOrGreaterThan("21.11.000")
        is_21_12_or_greater = isEqualsOrGreaterThan("21.12.000")
        is_21_13_or_greater = isEqualsOrGreaterThan("21.13.000")
        is_21_14_or_greater = isEqualsOrGreaterThan("21.14.000")
        is_21_15_or_greater = isEqualsOrGreaterThan("21.15.000")
        is_21_16_or_greater = isEqualsOrGreaterThan("21.16.000")
        is_21_17_or_greater = isEqualsOrGreaterThan("21.17.000")
        is_21_18_or_greater = isEqualsOrGreaterThan("21.18.000")
        is_21_19_or_greater = isEqualsOrGreaterThan("21.19.000")
        is_21_20_or_greater = isEqualsOrGreaterThan("21.20.000")
        is_21_21_or_greater = isEqualsOrGreaterThan("21.21.00")
        is_21_23_or_greater = isEqualsOrGreaterThan("21.23.000")
        is_21_24_or_greater = isEqualsOrGreaterThan("21.24.000")
        is_21_25_or_greater = isEqualsOrGreaterThan("21.25.000")
        is_21_26_or_greater = isEqualsOrGreaterThan("21.26.000")
        is_21_28_or_greater = isEqualsOrGreaterThan("21.28.000")
        is_21_29_or_greater = isEqualsOrGreaterThan("21.29.000")
        is_21_30_or_greater = isEqualsOrGreaterThan("21.30.000")
        is_21_31_or_greater = isEqualsOrGreaterThan("21.31.000")
        is_21_32_or_greater = isEqualsOrGreaterThan("21.32.0")
        is_21_33_or_greater = isEqualsOrGreaterThan("21.33.000")
        is_21_34_or_greater = isEqualsOrGreaterThan("21.34.000")
        is_21_35_or_greater = isEqualsOrGreaterThan("21.35.000")
        is_21_36_or_greater = isEqualsOrGreaterThan("21.36.00")
        is_21_38_or_greater = isEqualsOrGreaterThan("21.38.000")
        is_21_39_or_greater = isEqualsOrGreaterThan("21.39.000")
        is_21_40_or_greater = isEqualsOrGreaterThan("21.40.000")
        is_21_41_or_greater = isEqualsOrGreaterThan("21.41.000")
        is_21_42_or_greater = isEqualsOrGreaterThan("21.42.000")
        is_21_43_or_greater = isEqualsOrGreaterThan("21.43.000")
        is_21_44_or_greater = isEqualsOrGreaterThan("21.44.000")
        is_21_45_or_greater = isEqualsOrGreaterThan("21.45.00")
        is_21_46_or_greater = isEqualsOrGreaterThan("21.46.000")
        is_21_47_or_greater = isEqualsOrGreaterThan("21.47.000")
        is_21_49_or_greater = isEqualsOrGreaterThan("21.49.000")
        is_21_50_or_greater = isEqualsOrGreaterThan("21.50.000")
        is_21_51_or_greater = isEqualsOrGreaterThan("21.51.000")
    }
}
