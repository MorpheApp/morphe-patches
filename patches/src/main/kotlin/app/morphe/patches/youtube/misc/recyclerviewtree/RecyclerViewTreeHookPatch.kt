/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.misc.recyclerviewtree

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import java.lang.ref.WeakReference

private lateinit var addRecyclerViewTreeHookMethodRef : WeakReference<MutableMethod>
private var addRecyclerViewTreeHookInsertIndex = -1

fun addRecyclerViewTreeHook(classDescriptor: String) {
    val recyclerViewParameter = 2
    addRecyclerViewTreeHookMethodRef.get()!!.addInstruction(
        addRecyclerViewTreeHookInsertIndex,
        "invoke-static/range { p$recyclerViewParameter .. p$recyclerViewParameter }, " +
                "$classDescriptor->onFlyoutMenuCreate(Landroid/support/v7/widget/RecyclerView;)V",
    )
}


val recyclerViewTreeHookPatch = patch {
    dependsOn(sharedExtensionPatch)

    execute {
        RecyclerViewTreeObserverFingerprint.let {
            addRecyclerViewTreeHookMethodRef = WeakReference(it.method)
            addRecyclerViewTreeHookInsertIndex = it.instructionMatches.last().index + 1
        }
    }
}
