/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5697
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.sectionlist

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/shared/SectionList;"
private const val ACCESS_INTERFACE =
    $$"Lapp/morphe/extension/youtube/shared/SectionList$Access;"

val sectionListHookPatch = patch(description = "Hooks the controllers of the section lists, to reload and refresh the lists.") {
    dependsOn(sharedExtensionPatch)

    execute {
        val refreshMethod = SectionListRefreshFingerprint.method
        val refreshMatches = SectionListRefreshFingerprint.instructionMatches
        val reloadContinuationType = refreshMatches.first().fieldReference
        val hasContinuationMethod = refreshMatches[1].getMethodCalled()
        val reloadMethod = refreshMatches.last().getMethodCalled()
        val listViewField = SectionListControllerConstructorFingerprint.instructionMatches.first().fieldReference

        mutableClassDefBy(listViewField.definingClass).apply {
            addPatchInterface(ACCESS_INTERFACE, "patch_getListView", listViewField)
            addPatchInterface(
                ACCESS_INTERFACE,
                "patch_reload",
                """
                    sget-object v0, $reloadContinuationType
                    invoke-virtual { p0, v0 }, $hasContinuationMethod
                    move-result v0
                    if-eqz v0, :no_reload_continuation
                    invoke-virtual { p0 }, $reloadMethod
                    :no_reload_continuation
                    return v0
                """
            )
            addPatchInterface(
                ACCESS_INTERFACE,
                "patch_refresh",
                """
                    invoke-virtual { p0 }, ${refreshMethod.definingClass}->${refreshMethod.name}()V
                    return-void
                """
            )
        }

        SectionListControllerConstructorFingerprint.let {
            it.method.addInstruction(
                it.instructionMatches.last().index,
                "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->onCreated($ACCESS_INTERFACE)V"
            )
        }
    }
}
