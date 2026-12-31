/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.jam

import app.morphe.patcher.patch.patch
import app.morphe.patches.music.misc.extension.sharedExtensionPatch

// queue abi the last queueAccessPatch resolved so dependents resolve it once
internal var sharedQueueAbi: JamQueueAbi? = null
    private set

// read only access to the app's own queue, current and next, via YouTubeMusicBridge
internal val queueAccessPatch = patch {
    dependsOn(sharedExtensionPatch)

    execute {
        val queue = resolveJamQueueAbi()
        sharedQueueAbi = queue
        installJamQueueReadAccess(queue)
    }
}
