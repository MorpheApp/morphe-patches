/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.litho.filter

import app.morphe.patches.shared.misc.litho.context.conversionContextPatch
import app.morphe.patches.shared.misc.litho.filter.sharedLithoFilterPatch
import app.morphe.patches.youtube.layout.feedrefresh.keepPagesPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.fix.backtoexitgesture.fixBackToExitGesturePatch
import app.morphe.patches.youtube.misc.fix.descriptioncounts.fixDescriptionCountsPatch
import app.morphe.patches.youtube.misc.fix.imagegradient.fixImageGradientEdgesPatch
import app.morphe.patches.youtube.misc.fix.litholayout.fixLithoLayoutLoopPatch
import app.morphe.patches.youtube.misc.fix.verticalscroll.fixVerticalScrollPatch
import app.morphe.patches.youtube.misc.litho.rendernext.renderNextHookPatch
import app.morphe.patches.youtube.misc.playservice.is_21_06_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_15_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch

val lithoFilterPatch = sharedLithoFilterPatch(
    // Flag was removed in 21.15+.
    overrideUpbFeatureFlag = { !is_21_15_or_greater },
    removeFilteredListItems = true,
    // The sections that put their lists in order were added in 21.06.
    hasReorderedListSections = { is_21_06_or_greater }
) {
    dependsOn(
        sharedExtensionPatch,
        conversionContextPatch,
        versionCheckPatch,
        fixBackToExitGesturePatch,
        fixDescriptionCountsPatch,
        fixImageGradientEdgesPatch,
        fixLithoLayoutLoopPatch,
        fixVerticalScrollPatch,
        renderNextHookPatch,
        filteredListItemSpacingPatch,
        renderNextFilterPatch,
        keepPagesPatch
    )
}
