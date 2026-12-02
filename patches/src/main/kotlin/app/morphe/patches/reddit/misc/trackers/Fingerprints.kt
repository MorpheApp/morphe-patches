/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5576
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.misc.trackers

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall

internal const val APPS_FLYER_CLASS = "Lcom/appsflyer/AppsFlyerLib;"

/**
 * Initializes the AppsFlyer attribution SDK. Reddit 2026.10.0 does not include the SDK.
 */
internal object AppsFlyerInitFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        methodCall(
            definingClass = APPS_FLYER_CLASS,
            name = "init"
        )
    )
)
