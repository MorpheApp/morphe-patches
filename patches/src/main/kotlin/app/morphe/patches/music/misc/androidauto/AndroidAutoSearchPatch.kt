/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3852
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.androidauto

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val SEARCH_PATCH_CLASS =
    "Lapp/morphe/extension/music/patches/AndroidAutoSearchPatch;"
private const val SEARCH_REQUEST =
    $$"Lapp/morphe/extension/music/patches/AndroidAutoSearchPatch$SearchRequest;"
private const val FUTURE = "Lcom/google/common/util/concurrent/ListenableFuture;"

/** Replaces Android Auto's online search while preserving YTM's caller checks and local Library search. */
internal fun hookSearchRequests() {
    val deliverSearchResultsMethod = SearchResultDeliveryFingerprint.method
    val searchRequestClass = mutableClassDefBy(deliverSearchResultsMethod.definingClass)
    val queryField = searchRequestClass.instanceFields.single { it.type == "Ljava/lang/String;" }
    searchRequestClass.addPatchInterface(SEARCH_REQUEST, "patch_query", queryField)
    searchRequestClass.addPatchInterface(
        SEARCH_REQUEST,
        "patch_deliverSearchResults",
        deliverSearchResultsMethod
    )

    SearchRequestHandlerFingerprint.apply {
        val (_, onlineSearch, _, offlineResult) = instructionMatches
        val future = offlineResult.getInstruction<OneRegisterInstruction>().registerA
        method.addInstruction(offlineResult.index + 1,
            "invoke-static { p1, v$future }, $SEARCH_PATCH_CLASS->onOfflineSearch($SEARCH_REQUEST$FUTURE)V")

        // Existing jumps to this instruction must also run the hook before YTM sends the request.
        method.addInstructionsAtControlFlowLabel(onlineSearch.index, """
            invoke-static { p1 }, $SEARCH_PATCH_CLASS->handleSearch($SEARCH_REQUEST)Z
            move-result t0
            if-eqz t0, :native_search
            return-void
            :native_search
            nop
        """)
        method.addInstruction(0, "invoke-static { p1 }, $SEARCH_PATCH_CLASS->onSearchRequest($SEARCH_REQUEST)V")
    }
}
