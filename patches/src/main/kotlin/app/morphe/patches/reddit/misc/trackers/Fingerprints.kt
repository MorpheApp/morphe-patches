/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5576
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.misc.trackers

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall

/**
 * Initializes the AppsFlyer attribution SDK.
 */
internal object AppsFlyerInitFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        methodCall(
            definingClass = "Lcom/appsflyer/AppsFlyerLib;",
            name = "init"
        )
    )
)

/**
 * Starts the AppsFlyer attribution SDK session.
 */
internal object AppsFlyerStartFingerprint : Fingerprint(
    filters = listOf(
        methodCall(
            definingClass = "Lcom/appsflyer/AppsFlyerLib;",
            name = "start",
            parameters = listOf("Lcom/appsflyer/share/attribution/AppsFlyerRequestListener;")
        )
    )
)
