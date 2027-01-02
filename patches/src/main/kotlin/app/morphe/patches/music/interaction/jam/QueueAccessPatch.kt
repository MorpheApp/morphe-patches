/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.jam

import app.morphe.patcher.patch.patch
import app.morphe.patches.music.misc.extension.sharedExtensionPatch

// queue abi queueAccessPatch resolved so dependents resolve it once
internal lateinit var sharedQueueAbi: JamQueueAbi
    private set

// read only access to the app's own queue, current and next, via YouTubeMusicBridge
internal val queueAccessPatch = patch {
    dependsOn(sharedExtensionPatch)

    execute {
        sharedQueueAbi = resolveJamQueueAbi()
        installJamQueueReadAccess(sharedQueueAbi)
    }
}
